package com.vktea.audio;

import android.app.PendingIntent;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.SharedPreferences;
import android.os.Handler;
import android.os.Looper;
import android.widget.Toast;

import androidx.annotation.Nullable;
import androidx.core.content.ContextCompat;
import androidx.media3.common.AudioAttributes;
import androidx.media3.common.C;
import androidx.media3.common.Player;
import androidx.media3.common.PlaybackException;
import androidx.media3.common.Timeline;
import androidx.media3.common.util.UnstableApi;
import androidx.media3.exoplayer.ExoPlayer;
import androidx.media3.session.MediaSession;
import androidx.media3.session.MediaSessionService;

import com.vktea.ui.AudioPlayerActivity;
import com.vktea.R;
import com.vktea.auth.Session;
import com.vktea.audio.catalog.VkAudioRepository;

/** Owns the player independently of Activity and Fragment lifetimes. */
@UnstableApi
public class AudioPlaybackService extends MediaSessionService {
    static final String ACTION_WIDGET_TOGGLE = "com.vktea.audio.action.WIDGET_TOGGLE";

    @Nullable private ExoPlayer player;
    @Nullable private MediaSession session;
    @Nullable private SharedPreferences sessionPreferences;
    @Nullable private VkAudioRepository audioRepository;
    @Nullable private AudioQueueStore queueStore;
    @Nullable private AudioSleepTimer sleepTimer;
    @Nullable private AudioHttpRecovery httpRecovery;
    @Nullable private AudioBroadcastController audioBroadcast;
    @Nullable private CoverThemeController coverTheme;
    @Nullable private VkArtworkLoader vkArtworkLoader;
    @Nullable private String accountId;
    private final Handler checkpointHandler = new Handler(Looper.getMainLooper());
    private final Runnable checkpoint = new Runnable() {
        @Override public void run() {
            persistQueue();
            if (!stopping) checkpointHandler.postDelayed(this, 5000);
        }
    };
    private final Player.Listener queueListener = new Player.Listener() {
        @Override public void onTimelineChanged(Timeline timeline, int reason) {
            // After a failed restore, retain the previous snapshot until a new
            // non-empty queue is explicitly installed by a controller.
            if (reason == Player.TIMELINE_CHANGE_REASON_PLAYLIST_CHANGED
                    && player != null && player.getMediaItemCount() > 0) {
                preserveFailedRestore = false;
            }
        }
        @Override public void onPlayerError(PlaybackException error) {
            if (player != null) reportLocalPlaybackError(player, error);
        }
        @Override public void onEvents(Player player, Player.Events events) {
            if (coverTheme != null && (events.contains(Player.EVENT_MEDIA_ITEM_TRANSITION)
                    || events.contains(Player.EVENT_MEDIA_METADATA_CHANGED))) coverTheme.update();
            if (vkArtworkLoader != null && events.contains(Player.EVENT_MEDIA_ITEM_TRANSITION))
                vkArtworkLoader.select(player.getCurrentMediaItem());
            persistQueue();
            if (sessionAvailable()) AudioWidgetProvider.publish(AudioPlaybackService.this,
                    AudioPlaybackService.this, accountId, player);
        }
    };
    private boolean stopping;
    private int reportedExcluded;
    private boolean reportedQueueFailure;
    private boolean preserveFailedRestore;
    private boolean stopReceiverRegistered;
    private final Runnable widgetSessionListener = () -> {
        if (sessionAvailable() && player != null) {
            // A refreshed session must opt in again; never keep the previous session's status publisher.
            if (audioBroadcast != null && AudioBroadcastController.current() != audioBroadcast) {
                audioBroadcast.close();
                audioBroadcast = new AudioBroadcastController(this, player);
            }
            if (vkArtworkLoader != null) vkArtworkLoader.select(player.getCurrentMediaItem());
            AudioWidgetProvider.publish(this, this, accountId, player);
        }
    };

    private final BroadcastReceiver stopReceiver = new BroadcastReceiver() {
        @Override
        public void onReceive(Context context, Intent intent) {
            if (AudioPlayback.ACTION_STOP.equals(intent.getAction())) {
                stopPlayback();
            } else if (ACTION_WIDGET_TOGGLE.equals(intent.getAction())) {
                String mediaId = intent.getStringExtra(AudioWidgetProvider.EXTRA_MEDIA_ID);
                long generation = intent.getLongExtra(AudioWidgetProvider.EXTRA_GENERATION, -1);
                if (sessionAvailable() && player != null && player.getCurrentMediaItem() != null
                        && mediaId != null && mediaId.equals(player.getCurrentMediaItem().mediaId)
                        && AudioWidgetProvider.matches(context, generation, mediaId)) {
                    if (player.getPlayWhenReady()) player.pause(); else player.play();
                }
            } else if (sleepTimer != null) {
                sleepTimer.handle(intent);
            }
        }
    };

    private final SharedPreferences.OnSharedPreferenceChangeListener authListener =
            (preferences, key) -> {
                if (!Session.isAuthorized(this) || accountId == null
                        || !accountId.equals(Session.getUserId(this))) {
                    if (Looper.myLooper() == Looper.getMainLooper()) {
                        stopPlayback();
                    } else {
                        new Handler(Looper.getMainLooper()).post(this::stopPlayback);
                    }
                }
            };

    @Override
    public void onCreate() {
        super.onCreate();
        if (!Session.isAuthorized(this)) {
            stopPlayback();
            return;
        }

        // Session currently keeps its private preferences in this file. Observe
        // revocation as well as the explicit stop helper. On Android 11+ clear()
        // reports a null key; older Android versions do not notify clear() at
        // all, so Session.clear must keep calling AudioPlayback.stop.
        sessionPreferences = getSharedPreferences("session", MODE_PRIVATE);
        sessionPreferences.registerOnSharedPreferenceChangeListener(authListener);
        Session.addChangeListener(widgetSessionListener);
        IntentFilter commands = new IntentFilter(AudioPlayback.ACTION_STOP);
        commands.addAction(ACTION_WIDGET_TOGGLE);
        commands.addAction(AudioSleepTimer.ACTION_SET);
        commands.addAction(AudioSleepTimer.ACTION_EXPIRE);
        ContextCompat.registerReceiver(this, stopReceiver, commands, ContextCompat.RECEIVER_NOT_EXPORTED);
        stopReceiverRegistered = true;

        accountId = Session.getUserId(this);
        queueStore = new AudioQueueStore(this);
        audioRepository = VkAudioRepository.create(this);
        AudioSourceErrorTracker sourceErrors = new AudioSourceErrorTracker();
        player = new ExoPlayer.Builder(this)
                .setMediaSourceFactory(new VkAudioMediaSourceFactory(this, audioRepository,
                        this::sessionAvailable, sourceErrors))
                .setAudioAttributes(new AudioAttributes.Builder()
                        .setUsage(C.USAGE_MEDIA)
                        .setContentType(C.AUDIO_CONTENT_TYPE_MUSIC)
                        .build(), true)
                .setHandleAudioBecomingNoisy(true)
                .setWakeMode(C.WAKE_MODE_LOCAL)
                .build();
        httpRecovery = new AudioHttpRecovery(player, new Handler(Looper.getMainLooper()),
                sourceErrors, this::sessionAvailable, Session::generation);
        sleepTimer = new AudioSleepTimer(this, player);
        audioBroadcast = new AudioBroadcastController(this, player);
        AudioQueueStore.Result restored = queueStore.restore(player, accountId);
        reportRestoredQueue(restored);
        // Prepare without playing so external transport controls can resume after restoration.
        if (player.getMediaItemCount() > 0) player.prepare();
        coverTheme = new CoverThemeController(this, player);
        vkArtworkLoader = new VkArtworkLoader(this, audioRepository, this::sessionAvailable, this::acceptCoverArtwork);
        player.addListener(queueListener);
        coverTheme.update();
        vkArtworkLoader.select(player.getCurrentMediaItem());
        AudioWidgetProvider.publish(this, this, accountId, player);
        checkpointHandler.postDelayed(checkpoint, 5000);
        Intent openPlayer = new Intent(this, AudioPlayerActivity.class)
                .addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP | Intent.FLAG_ACTIVITY_CLEAR_TOP);
        PendingIntent sessionActivity = PendingIntent.getActivity(this, 1, openPlayer,
                PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
        session = new MediaSession.Builder(this, player)
                .setSessionActivity(sessionActivity)
                .setCallback(new AudioSessionCallback(this, this::sessionAvailable))
                .build();
    }

    @Nullable
    @Override
    public MediaSession onGetSession(MediaSession.ControllerInfo controllerInfo) {
        if (!sessionAvailable() || !AudioSessionCallback.allowsController(controllerInfo)) {
            return null;
        }
        return session;
    }

    @Override
    public int onStartCommand(@Nullable Intent intent, int flags, int startId) {
        super.onStartCommand(intent, flags, startId);
        return START_NOT_STICKY;
    }

    @Override
    public void onTaskRemoved(@Nullable Intent rootIntent) {
        if (!isPlaybackOngoing()) {
            // Disconnect even bound external controllers when playback is idle.
            stopPlayback();
        }
    }

    private boolean sessionAvailable() {
        return !stopping && accountId != null && Session.isAuthorized(this)
                && accountId.equals(Session.getUserId(this));
    }

    private void persistQueue() {
        if (!stopping && player != null && queueStore != null && accountId != null
                && Session.isAuthorized(this) && accountId.equals(Session.getUserId(this))) {
            if (preserveFailedRestore) return;
            AudioQueueStore.Result result = queueStore.save(player, accountId);
            if (result.failed && !reportedQueueFailure) {
                AudioQueueNotice.record(this, accountId, 0, 0, false, true);
                Toast.makeText(this, R.string.audio_queue_state_failed, Toast.LENGTH_LONG).show();
            }
            reportedQueueFailure = result.failed;
            if (result.excluded > reportedExcluded) {
                AudioQueueNotice.record(this, accountId, result.excluded, 0, false, false);
                Toast.makeText(this, getString(R.string.audio_queue_items_not_saved, result.excluded),
                        Toast.LENGTH_LONG).show();
            }
            reportedExcluded = result.excluded;
        }
    }

    void reportRestoredQueue(AudioQueueStore.Result result) {
        preserveFailedRestore = result.failed;
        if (result.excluded > 0 || result.unavailable > 0 || result.failed) {
            AudioQueueNotice.record(this, accountId, result.excluded, result.unavailable, false, result.failed);
            if (result.failed) {
                Toast.makeText(this, R.string.audio_queue_state_failed, Toast.LENGTH_LONG).show();
                return;
            }
            Toast.makeText(this, getString(R.string.audio_queue_items_not_restored,
                    result.excluded, result.unavailable), Toast.LENGTH_LONG).show();
        }
    }

    void reportLocalPlaybackError(Player player, PlaybackException error) {
        androidx.media3.common.MediaItem item = player.getCurrentMediaItem();
        if (item == null || item.localConfiguration == null
                || !"content".equalsIgnoreCase(item.localConfiguration.uri.getScheme())) return;
        boolean inaccessible = error.errorCode == PlaybackException.ERROR_CODE_IO_FILE_NOT_FOUND
                || error.errorCode == PlaybackException.ERROR_CODE_IO_NO_PERMISSION;
        Throwable cause = error;
        for (int depth = 0; !inaccessible && cause != null && depth < 20; depth++) {
            inaccessible = cause instanceof java.io.FileNotFoundException || cause instanceof SecurityException;
            Throwable next = cause.getCause();
            if (next == cause) break;
            cause = next;
        }
        if (inaccessible && sessionAvailable()) {
            AudioQueueNotice.record(this, accountId, 0, 0, true, false);
            Toast.makeText(this, R.string.audio_local_item_unavailable, Toast.LENGTH_LONG).show();
        }
    }

    /** Main-thread handoff from the optional trusted VK artwork loader. */
    public void acceptCoverArtwork(String mediaId, @Nullable byte[] bytes) {
        if (coverTheme != null && sessionAvailable()) coverTheme.acceptVkArtwork(mediaId, bytes);
    }

    private void stopPlayback() {
        if (stopping) {
            return;
        }
        persistQueue();
        stopping = true;
        AudioArtworkSources.clear();
        CurrentAudioArtwork.clear();
        if (vkArtworkLoader != null) { vkArtworkLoader.close(); vkArtworkLoader = null; }
        if (coverTheme != null) { coverTheme.close(); coverTheme = null; }
        AudioWidgetProvider.clearFromService(this, this);
        checkpointHandler.removeCallbacks(checkpoint);
        if (sleepTimer != null) {
            sleepTimer.close();
            sleepTimer = null;
        }
        if (httpRecovery != null) {
            httpRecovery.close();
            httpRecovery = null;
        }
        if (audioBroadcast != null) {
            audioBroadcast.close();
            audioBroadcast = null;
        }
        if (player != null) player.removeListener(queueListener);
        AudioSources.clear();
        if (audioRepository != null) {
            audioRepository.close();
            audioRepository = null;
        }
        if (player != null) {
            player.pause();
            player.stop();
            player.clearMediaItems();
        }
        if (session != null) {
            session.release();
            session = null;
        }
        if (player != null) {
            player.release();
            player = null;
        }
        stopSelf();
    }

    @Override
    public void onDestroy() {
        Session.removeChangeListener(widgetSessionListener);
        if (stopReceiverRegistered) {
            unregisterReceiver(stopReceiver);
            stopReceiverRegistered = false;
        }
        if (sessionPreferences != null) {
            sessionPreferences.unregisterOnSharedPreferenceChangeListener(authListener);
            sessionPreferences = null;
        }
        stopPlayback();
        super.onDestroy();
    }
}
