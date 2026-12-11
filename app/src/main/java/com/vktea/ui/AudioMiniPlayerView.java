package com.vktea.ui;

import android.content.Context;
import android.os.Handler;
import android.os.Looper;
import android.util.AttributeSet;
import android.view.LayoutInflater;
import android.view.View;
import android.widget.FrameLayout;
import android.widget.ImageButton;
import android.widget.ImageView;
import android.widget.ProgressBar;
import android.widget.TextView;

import androidx.annotation.Nullable;
import androidx.core.content.ContextCompat;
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
    private ListenableFuture<MediaController> future;
    private MediaController controller;
    private final Runnable artworkListener = () -> { if (started) render(controller); };
    private final Player.Listener listener = new Player.Listener() {
        @Override public void onEvents(Player player, Player.Events events) { render(player); }
    };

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
    }

    public void start() {
        if (started) return;
        started = true;
        CurrentAudioArtwork.addListener(artworkListener);
        if (progress != null) handler.post(progressTick);
        ListenableFuture<MediaController> pending = AudioPlayback.connect(getContext(), new MediaController.Listener() {
            @Override public void onDisconnected(MediaController disconnected) {
                if (controller == disconnected) {
                    disconnected.removeListener(listener);
                    controller = null;
                    render(null);
                }
            }
        });
        future = pending;
        pending.addListener(() -> {
            if (!started || future != pending) return;
            try {
                controller = pending.get();
                controller.addListener(listener);
                render(controller);
            } catch (CancellationException ignored) {
                render(null);
            } catch (InterruptedException ignored) {
                Thread.currentThread().interrupt();
                render(null);
            } catch (ExecutionException ignored) { render(null); }
        }, ContextCompat.getMainExecutor(getContext()));
    }

    public void stop() {
        started = false;
        CurrentAudioArtwork.removeListener(artworkListener);
        handler.removeCallbacks(progressTick);
        if (controller != null) controller.removeListener(listener);
        controller = null;
        if (future != null) MediaController.releaseFuture(future);
        future = null;
    }

    void render(@Nullable Player player) {
        if (player == null || player.getCurrentMediaItem() == null) {
            setVisibility(GONE);
            return;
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
}
