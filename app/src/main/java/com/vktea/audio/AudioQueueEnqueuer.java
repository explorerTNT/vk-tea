package com.vktea.audio;

import android.content.Context;

import androidx.annotation.Nullable;
import androidx.media3.common.MediaItem;
import androidx.media3.common.Player;
import androidx.media3.common.util.UnstableApi;

import com.vktea.audio.catalog.VkAudioTrack;
import com.vktea.auth.Session;

import java.util.Collections;
import java.util.Map;
import java.util.WeakHashMap;

/** User-initiated queue append; a MediaController command is not an acknowledgement. */
@UnstableApi
public final class AudioQueueEnqueuer {
    /** One unresolved add per controller. Weak keys allow released controllers to disappear. */
    private static final Map<Player, String> IN_FLIGHT = new WeakHashMap<>();
    private AudioQueueEnqueuer() { }

    public enum Result { REQUESTED, REQUESTED_TEMPORARY, REQUESTED_PAUSED, REQUESTED_TEMPORARY_PAUSED,
        UNAVAILABLE, DUPLICATE, FULL,
        NO_PLAYER, SESSION_CHANGED, PENDING, UNCONFIRMED }

    public static Result request(Context context, @Nullable Player player, @Nullable VkAudioTrack track,
                                 long expectedSession) {
        synchronized (Session.class) {
            Session.Snapshot session = Session.snapshot(context);
            if (session.generation != expectedSession || session.token == null || session.token.isEmpty()
                    || session.userId == null || session.userId.isEmpty()) return Result.SESSION_CHANGED;
            if (track == null || !track.available) return Result.UNAVAILABLE;
            if (player == null) return Result.NO_PLAYER;
            try {
                if (!player.isCommandAvailable(Player.COMMAND_GET_TIMELINE)
                        || !player.isCommandAvailable(Player.COMMAND_CHANGE_MEDIA_ITEMS)) return Result.NO_PLAYER;
                int count = player.getMediaItemCount();
                boolean temporary = false;
                String pending = IN_FLIGHT.get(player);
                boolean pendingVisible = false, duplicate = false;
                for (int i = 0; i < count; i++) {
                    MediaItem queued = player.getMediaItemAt(i);
                    if (queued.mediaId.equals(pending)) pendingVisible = true;
                    if (track.mediaId().equals(queued.mediaId)) duplicate = true;
                    if (!VkAudioIds.isVk(queued)) temporary = true;
                }
                if (pending != null && !pendingVisible) return Result.PENDING;
                if (pendingVisible) IN_FLIGHT.remove(player);
                if (duplicate) return Result.DUPLICATE;
                if (count >= AudioQueueStore.MAX_ITEMS) return Result.FULL;
                // An empty or ended player could start the appended item by itself.
                boolean pausedToAvoidAutoplay = player.getPlayWhenReady()
                        && (count == 0 || player.getPlaybackState() == Player.STATE_ENDED);
                if (pausedToAvoidAutoplay) {
                    if (!player.isCommandAvailable(Player.COMMAND_PLAY_PAUSE)) return Result.NO_PLAYER;
                    player.pause();
                }
                // access_key remains in the existing session-bound in-memory map; neither
                // it nor a temporary CDN URL is placed in the controller command.
                AudioSources.rememberTracks(context.getApplicationContext(), Collections.singletonList(track));
                MediaItem item = new MediaItem.Builder().setMediaId(track.mediaId())
                        .setMediaMetadata(track.toMediaItem().mediaMetadata).build();
                // If submission throws, the command outcome is unknown. Keep the guard
                // until the item is visible or the caller reconnects a new controller.
                IN_FLIGHT.put(player, track.mediaId());
                player.addMediaItem(item);
                if (pausedToAvoidAutoplay)
                    return temporary ? Result.REQUESTED_TEMPORARY_PAUSED : Result.REQUESTED_PAUSED;
                return temporary ? Result.REQUESTED_TEMPORARY : Result.REQUESTED;
            } catch (RuntimeException ignored) {
                // A controller can disconnect while a command is being submitted.
                // Its final outcome is unknown, so avoid retrying automatically.
                return Result.UNCONFIRMED;
            }
        }
    }
}
