package com.vktea.ui;

import android.content.Context;
import android.os.Handler;
import android.os.Looper;
import android.util.AttributeSet;
import android.view.LayoutInflater;
import android.view.MotionEvent;
import android.view.VelocityTracker;
import android.view.View;
import android.view.ViewConfiguration;
import android.widget.FrameLayout;
import android.widget.ImageButton;
import android.widget.ImageView;
import android.widget.ProgressBar;
import android.widget.TextView;

import androidx.annotation.Nullable;
import androidx.core.content.ContextCompat;
import androidx.core.view.ViewCompat;
import androidx.core.view.accessibility.AccessibilityNodeInfoCompat;
import androidx.core.view.accessibility.AccessibilityNodeInfoCompat.AccessibilityActionCompat;
import androidx.media3.common.Player;
import androidx.media3.common.C;
import androidx.media3.session.MediaController;

import com.google.common.util.concurrent.ListenableFuture;
import com.vktea.R;
import com.vktea.audio.AudioPlayback;
import com.vktea.audio.AudioUi;
import com.vktea.audio.CurrentAudioArtwork;

import java.util.concurrent.CancellationException;
import java.util.concurrent.ExecutionException;

/** A compact controller shared by all main sections. It never owns or clears the queue. */
public class AudioMiniPlayerView extends FrameLayout {
    /** Анимации жеста скрытия; в тестах их заменяют мгновенными. */
    interface Motion {
        void hide(View view, Runnable end);
        void restore(View view);
    }
    private static final Motion ANIMATED = new Motion() {
        @Override public void hide(View view, Runnable end) {
            view.animate().translationY(view.getHeight()).alpha(0f).setDuration(220).withEndAction(end).start();
        }
        @Override public void restore(View view) {
            view.animate().translationY(0f).alpha(1f).setDuration(150).start();
        }
    };
    private final TextView title;
    private final TextView artist;
    private final ImageButton play;
    @Nullable private final ImageView artwork;
    @Nullable private final ImageButton next;
    @Nullable private final ProgressBar progress;
    private final Handler handler = new Handler(Looper.getMainLooper());
    private final Runnable progressTick = new Runnable() {
        @Override public void run() {
            updateProgress();
            if (started && progress != null) handler.postDelayed(this, 1000);
        }
    };
    private boolean started;
    /** Плашку уже показывали с проигрыванием: после паузы она остаётся, пока её не смахнут. */
    private boolean engaged;
    private ListenableFuture<MediaController> future;
    private Player controller;
    private final Runnable artworkListener = () -> { if (started) render(controller); };
    private final Player.Listener listener = new Player.Listener() {
        @Override public void onEvents(Player player, Player.Events events) { render(player); }
    };
    /** Свайк вниз (современная тема) прячет плашку до следующего запуска музыки. */
    private boolean dismissed, dismissing, pauseOnConnect;
    private boolean dragging, decided;
    private float downX, downY;
    private int touchSlop, flingSpeed;
    private VelocityTracker velocity;
    Motion motion = ANIMATED;

    public AudioMiniPlayerView(Context context, @Nullable AttributeSet attributes) {
        super(context, attributes);
        LayoutInflater.from(context).inflate(AppearanceSettings.isStyleB(context)
                ? R.layout.view_audio_mini_player_style_b : R.layout.view_audio_mini_player, this, true);
        title = findViewById(R.id.audio_mini_title);
        artist = findViewById(R.id.audio_mini_artist);
        play = findViewById(R.id.audio_mini_play);
        artwork = AppearanceSettings.isStyleB(context) ? findViewById(R.id.audio_mini_icon) : null;
        if (artwork != null) artwork.setClipToOutline(true);
        next = findViewById(R.id.audio_style_b_next);
        progress = findViewById(R.id.audio_style_b_progress);
        findViewById(R.id.audio_mini_open).setOnClickListener(v -> AudioUi.openPlayer(getContext()));
        play.setOnClickListener(v -> { if (controller != null) AudioUi.togglePlay(controller); });
        if (next != null) next.setOnClickListener(v -> {
            if (controller != null && controller.isCommandAvailable(Player.COMMAND_SEEK_TO_NEXT)) controller.seekToNext();
        });
        setVisibility(GONE);
        ViewConfiguration configuration = ViewConfiguration.get(context);
        touchSlop = configuration.getScaledTouchSlop();
        flingSpeed = configuration.getScaledMinimumFlingVelocity() * 6;
        if (AppearanceSettings.isStyleB(context)) {
            // Жест не единственный путь: TalkBack предлагает то же действие в списке действий.
            ViewCompat.replaceAccessibilityAction(this, AccessibilityActionCompat.ACTION_DISMISS,
                    context.getString(R.string.audio_mini_dismiss), (view, arguments) -> { dismiss(); return true; });
        }
    }

    public void start() {
        if (started) return;
        started = true;
        CurrentAudioArtwork.addListener(artworkListener);
        if (progress != null) handler.post(progressTick);
        ListenableFuture<MediaController> pending = AudioPlayback.connect(getContext(), new MediaController.Listener() {
            @Override public void onDisconnected(MediaController disconnected) {
                if (controller == disconnected) attach(null);
            }
        });
        future = pending;
        pending.addListener(() -> {
            if (!started || future != pending) return;
            try {
                attach(pending.get());
            } catch (CancellationException ignored) {
                attach(null);
            } catch (InterruptedException ignored) {
                Thread.currentThread().interrupt();
                attach(null);
            } catch (ExecutionException ignored) { attach(null); }
        }, ContextCompat.getMainExecutor(getContext()));
    }

    public void stop() {
        started = false;
        CurrentAudioArtwork.removeListener(artworkListener);
        handler.removeCallbacks(progressTick);
        attach(null);
        if (future != null) MediaController.releaseFuture(future);
        future = null;
    }

    /** Привязывает плеера службы; в тестах вместо службы подключают двойника. */
    void attach(@Nullable Player player) {
        if (controller != null) controller.removeListener(listener);
        controller = player;
        if (player != null) {
            player.addListener(listener);
            // Плашку свайпнули раньше, чем служба ответила: паузу отдаём ей сразу при встрече.
            if (pauseOnConnect && player.isCommandAvailable(Player.COMMAND_PLAY_PAUSE)) {
                player.pause();
                pauseOnConnect = false;
            }
        }
        render(player);
    }

    void render(@Nullable Player player) {
        if (player == null || player.getCurrentMediaItem() == null) {
            setVisibility(GONE);
            return;
        }
        // После запуска приложения плашка появляется только вместе с проигрыванием:
        // восстановленная очередь, которую никто не слушает, её не показывает.
        if (player.getPlayWhenReady()) engaged = true;
        if (!engaged) {
            setVisibility(GONE);
            return;
        }
        if (dismissed) {
            // Свайк действует до следующего запуска: на паузе плашки нет, заиграло - вернулась.
            if (!player.getPlayWhenReady()) {
                if (!dismissing) setVisibility(GONE);
                return;
            }
            dismissed = false;
        }
        setVisibility(View.VISIBLE);
        title.setText(AudioUi.title(getContext(), player.getCurrentMediaItem()));
        artist.setText(AudioUi.artist(getContext(), player.getCurrentMediaItem()));
        if (progress != null) findViewById(R.id.audio_mini_open).setContentDescription(
                getContext().getString(R.string.audio_style_b_open, title.getText(), artist.getText()));
        if (artwork != null) AudioStyleBArtwork.bind(artwork, player.getCurrentMediaItem());
        if (next != null) next.setEnabled(player.isCommandAvailable(Player.COMMAND_SEEK_TO_NEXT));
        updateProgress();
        boolean playing = player.getPlayWhenReady();
        play.setImageResource(playing ? R.drawable.audio_mini_pause : R.drawable.audio_mini_play);
        play.setContentDescription(getContext().getString(playing
                ? R.string.audio_player_pause : R.string.audio_player_play));
        play.setEnabled(player.isCommandAvailable(Player.COMMAND_PLAY_PAUSE));
    }

    private void updateProgress() {
        if (progress == null) return;
        long duration = controller == null ? C.TIME_UNSET : controller.getDuration();
        long position = controller == null ? 0 : controller.getCurrentPosition();
        progress.setProgress(duration > 0 && duration != C.TIME_UNSET
                ? (int) Math.max(0, Math.min(1000, 1000.0 * position / duration)) : 0);
    }

    /** Прячет плашку и ставит трек на паузу; очередь и позиция остаются, как они были. */
    void dismiss() {
        if (dismissed) return;
        dismissed = true;
        dismissing = true;
        if (controller != null && controller.isCommandAvailable(Player.COMMAND_PLAY_PAUSE)) controller.pause();
        else pauseOnConnect = true;
        motion.hide(this, this::hideNow);
        // Если анимацию кто-то отменил, плашка всё равно должна уйти.
        postDelayed(this::hideNow, 600);
    }

    private void hideNow() {
        if (!dismissing) return;
        dismissing = false;
        setTranslationY(0f);
        setAlpha(1f);
        setVisibility(GONE);
    }

    private boolean swipeEnabled() {
        return AppearanceSettings.isStyleB(getContext()) && !dismissed;
    }

    /** Вертикальный жест вниз забираем у кнопок плашки, остальное оставляем им. */
    @Override public boolean onInterceptTouchEvent(MotionEvent event) {
        if (!swipeEnabled()) return super.onInterceptTouchEvent(event);
        switch (event.getActionMasked()) {
            case MotionEvent.ACTION_DOWN:
                downX = event.getX();
                downY = event.getY();
                dragging = false;
                decided = false;
                releaseTracker();
                velocity = VelocityTracker.obtain();
                velocity.addMovement(event);
                return false;
            case MotionEvent.ACTION_MOVE:
                if (velocity == null) return false;
                velocity.addMovement(event);
                float dx = Math.abs(event.getX() - downX);
                float dy = event.getY() - downY;
                if (!decided && (dy > touchSlop || dx > touchSlop)) {
                    decided = true;
                    dragging = dy > dx * 1.5f;
                }
                return dragging;
            case MotionEvent.ACTION_UP:
            case MotionEvent.ACTION_CANCEL:
                return false;
            default:
                return false;
        }
    }

    @Override public boolean onTouchEvent(MotionEvent event) {
        if (!dragging) return super.onTouchEvent(event);
        switch (event.getActionMasked()) {
            case MotionEvent.ACTION_MOVE:
                if (velocity != null) velocity.addMovement(event);
                float travel = Math.max(0f, event.getY() - downY);
                setTranslationY(travel * 0.6f);
                setAlpha(1f - 0.5f * Math.min(1f, travel / Math.max(1, getHeight())));
                return true;
            case MotionEvent.ACTION_UP:
                float pulled = Math.max(0f, event.getY() - downY);
                float speed = 0f;
                if (velocity != null) {
                    velocity.computeCurrentVelocity(1000);
                    speed = velocity.getYVelocity();
                }
                releaseTracker();
                dragging = false;
                // Потянули на треть высоты или резко свайпнули вниз - уходит, иначе возвращается на место.
                if (pulled > getHeight() * 0.35f || speed > flingSpeed) dismiss();
                else motion.restore(this);
                return true;
            case MotionEvent.ACTION_CANCEL:
                releaseTracker();
                dragging = false;
                motion.restore(this);
                return true;
            default:
                return true;
        }
    }

    private void releaseTracker() {
        if (velocity != null) {
            velocity.recycle();
            velocity = null;
        }
    }
}
