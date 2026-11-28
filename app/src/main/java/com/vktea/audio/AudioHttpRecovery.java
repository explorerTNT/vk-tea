package com.vktea.audio;

import android.os.Handler;

import androidx.annotation.Nullable;
import androidx.media3.common.MediaItem;
import androidx.media3.common.PlaybackException;
import androidx.media3.common.Player;
import androidx.media3.common.Timeline;
import androidx.media3.common.util.UnstableApi;

import com.vktea.auth.Session;

import java.util.Objects;
import java.util.function.BooleanSupplier;
import java.util.function.LongSupplier;
import java.util.function.Consumer;

/** Bounded, fail-closed recovery for a 404 tied to the currently playing VK source. */
@UnstableApi
final class AudioHttpRecovery implements Player.Listener, AutoCloseable {
    private final Player player;
    private final Consumer<Runnable> schedule;
    private final Consumer<Runnable> cancel;
    private final AudioSourceErrorTracker sourceErrors;
    private final BooleanSupplier authorized;
    private final LongSupplier sessionGeneration;
    @Nullable private Runnable pending;
    @Nullable private String attemptedId;
    private int attemptedIndex = -1;
    private boolean attempted;
    private boolean closed;

    AudioHttpRecovery(Player player, Handler handler, AudioSourceErrorTracker sourceErrors,
                      BooleanSupplier authorized, LongSupplier sessionGeneration) {
        this(player, handler::post, handler::removeCallbacks, sourceErrors, authorized, sessionGeneration);
    }

    AudioHttpRecovery(Player player, Consumer<Runnable> schedule, Consumer<Runnable> cancel,
                      AudioSourceErrorTracker sourceErrors, BooleanSupplier authorized,
                      LongSupplier sessionGeneration) {
        this.player = player;
        this.schedule = schedule;
        this.cancel = cancel;
        this.sourceErrors = sourceErrors;
        this.authorized = authorized;
        this.sessionGeneration = sessionGeneration;
        player.addListener(this);
    }

    @Override public void onPlayerError(PlaybackException error) {
        if (closed || !authorized.getAsBoolean()) return;
        long session = sessionGeneration.getAsLong();
        AudioSourceErrorTracker.Failure sourceFailure = sourceErrors.consume(error, session);
        String sourceId = sourceFailure == null ? null : sourceFailure.mediaId;
        MediaItem item = player.getCurrentMediaItem();
        int index = player.getCurrentMediaItemIndex();
        if (sourceId == null || item == null || !VkAudioIds.isVk(item)
                || !sourceId.equals(item.mediaId) || !uniqueInQueue(sourceId)
                || error.errorCode != PlaybackException.ERROR_CODE_IO_BAD_HTTP_STATUS
                || !player.getPlayWhenReady()) return;
        if (!Objects.equals(attemptedId, sourceId) || attemptedIndex != index) {
            attemptedId = sourceId;
            attemptedIndex = index;
            attempted = false;
        }
        if (attempted || pending != null) return;
        attempted = true;
        long position = player.getCurrentPosition();
        Runnable retry = () -> {
            pending = null;
            synchronized (Session.class) {
                MediaItem current = player.getCurrentMediaItem();
                if (closed || !authorized.getAsBoolean() || session != sessionGeneration.getAsLong()
                        || current == null || !sourceId.equals(current.mediaId)
                        || player.getCurrentMediaItemIndex() != index || !uniqueInQueue(sourceId)
                        || player.getCurrentPosition() != position || !player.getPlayWhenReady()
                        || player.getPlayerError() != error || player.getPlaybackState() != Player.STATE_IDLE) return;
                // The exact source checks this generation again on Media3's playback thread,
                // before it captures credentials for the new getById request.
                sourceFailure.source.arm(session);
                player.prepare();
            }
        };
        pending = retry;
        schedule.accept(retry);
    }

    private boolean uniqueInQueue(String id) {
        int matches = 0;
        for (int i = 0; i < player.getMediaItemCount(); i++) {
            if (id.equals(player.getMediaItemAt(i).mediaId) && ++matches > 1) return false;
        }
        return matches == 1;
    }

    @Override public void onMediaItemTransition(@Nullable MediaItem item, int reason) {
        cancelPending();
        int index = player.getCurrentMediaItemIndex();
        String id = item == null ? null : item.mediaId;
        if (!Objects.equals(attemptedId, id) || index != attemptedIndex
                || reason == Player.MEDIA_ITEM_TRANSITION_REASON_AUTO
                || reason == Player.MEDIA_ITEM_TRANSITION_REASON_REPEAT
                || reason == Player.MEDIA_ITEM_TRANSITION_REASON_SEEK) {
            attempted = false;
            attemptedId = id;
            attemptedIndex = index;
        }
    }

    @Override public void onPlayWhenReadyChanged(boolean playWhenReady, int reason) {
        if (!playWhenReady) cancelPending();
    }

    @Override public void onPositionDiscontinuity(Player.PositionInfo oldPosition,
                                                   Player.PositionInfo newPosition, int reason) {
        if (reason == Player.DISCONTINUITY_REASON_SEEK) {
            cancelPending();
            attempted = false;
        } else if (reason == Player.DISCONTINUITY_REASON_SEEK_ADJUSTMENT) {
            // Media3 can adjust a seek while preparing; do not reset the retry budget.
            cancelPending();
        }
    }

    @Override public void onTimelineChanged(Timeline timeline, int reason) {
        if (reason == Player.TIMELINE_CHANGE_REASON_PLAYLIST_CHANGED) cancelPending();
    }

    private void cancelPending() {
        if (pending != null) cancel.accept(pending);
        pending = null;
    }

    @Override public void close() {
        if (closed) return;
        closed = true;
        cancelPending();
        player.removeListener(this);
        sourceErrors.clear();
    }
}
