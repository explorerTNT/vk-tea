package com.vktea.msg;

import android.app.Activity;
import android.widget.Toast;

import androidx.core.content.ContextCompat;
import androidx.media3.common.MediaItem;
import androidx.media3.common.Player;
import androidx.media3.common.util.UnstableApi;
import androidx.media3.session.MediaController;

import com.google.common.util.concurrent.ListenableFuture;
import com.vktea.R;
import com.vktea.audio.AudioPlayback;
import com.vktea.audio.AudioSources;
import com.vktea.audio.AudioUi;
import com.vktea.audio.catalog.VkAudioTrack;
import com.vktea.auth.Session;

import java.util.Collections;
import java.util.concurrent.ExecutionException;

/** Starts a selected VK music attachment through the existing background player. */
@androidx.annotation.OptIn(markerClass = UnstableApi.class)
public final class ChatAudioPlayer {
    private final Activity activity;
    private ListenableFuture<MediaController> pending;
    private long requestGeneration;

    public ChatAudioPlayer(Activity activity) { this.activity = activity; }

    static boolean canPlay(ChatAttachment attachment) {
        return attachment != null && "audio".equals(attachment.type)
                && attachment.id > 0 && attachment.ownerId != 0;
    }

    public void play(ChatAttachment attachment) {
        if (!canPlay(attachment)) return;
        close();
        final long request = requestGeneration;
        final long session = Session.generation();
        VkAudioTrack track = new VkAudioTrack(attachment.id, attachment.ownerId, attachment.audioArtist,
                attachment.title, attachment.duration, attachment.url, attachment.accessKey, true);
        ListenableFuture<MediaController> future = AudioPlayback.connect(activity);
        pending = future;
        future.addListener(() -> {
            if (pending != future || requestGeneration != request) return;
            try {
                MediaController controller = future.get();
                synchronized (Session.class) {
                    if (session != Session.generation() || !Session.isAuthorized(activity)
                            || activity.isFinishing() || activity.isDestroyed()) return;
                    if (!controller.isConnected()
                            || !controller.isCommandAvailable(Player.COMMAND_CHANGE_MEDIA_ITEMS)
                            || !controller.isCommandAvailable(Player.COMMAND_PREPARE)
                            || !controller.isCommandAvailable(Player.COMMAND_PLAY_PAUSE)) {
                        showError();
                        return;
                    }
                    AudioSources.rememberTracks(activity, Collections.singletonList(track));
                    // Keep the access key and CDN URL out of the controller command.
                    MediaItem item = new MediaItem.Builder().setMediaId(track.mediaId())
                            .setMediaMetadata(track.toMediaItem().mediaMetadata).build();
                    controller.setMediaItems(Collections.singletonList(item), 0, 0);
                    controller.prepare();
                    controller.play();
                    AudioUi.openPlayer(activity);
                }
            } catch (ExecutionException | RuntimeException ignored) {
                showError();
            } catch (InterruptedException ignored) {
                Thread.currentThread().interrupt();
                showError();
            } finally {
                if (pending == future) {
                    pending = null;
                    MediaController.releaseFuture(future);
                }
            }
        }, ContextCompat.getMainExecutor(activity));
    }

    public void close() {
        requestGeneration++;
        if (pending != null) MediaController.releaseFuture(pending);
        pending = null;
    }

    private void showError() {
        if (!activity.isFinishing() && !activity.isDestroyed())
            Toast.makeText(activity, R.string.audio_connection_failed, Toast.LENGTH_SHORT).show();
    }
}
