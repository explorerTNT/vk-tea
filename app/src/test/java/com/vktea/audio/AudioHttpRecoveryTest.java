package com.vktea.audio;

import static org.junit.Assert.*;
import static org.robolectric.Shadows.shadowOf;

import android.net.Uri;
import android.os.Handler;
import android.os.Looper;

import androidx.media3.common.ForwardingPlayer;
import androidx.media3.common.MediaItem;
import androidx.media3.common.PlaybackException;
import androidx.media3.common.Player;
import androidx.media3.common.util.UnstableApi;
import androidx.media3.datasource.DataSpec;
import androidx.media3.datasource.HttpDataSource;
import androidx.media3.exoplayer.ExoPlayer;

import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.annotation.Config;
import org.robolectric.annotation.LooperMode;

import java.util.Arrays;
import java.util.Collections;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicLong;

@UnstableApi
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 28)
@LooperMode(LooperMode.Mode.PAUSED)
public class AudioHttpRecoveryTest {
    private ExoPlayer timeline;
    private SyntheticPlayer player;
    private AudioSourceErrorTracker errors;
    private AudioHttpRecovery recovery;
    private AtomicLong session;
    private AtomicBoolean authorized;
    private final AudioSourceErrorTracker.SourceKey source = new AudioSourceErrorTracker.SourceKey();

    @Before public void setup() {
        timeline = new ExoPlayer.Builder(RuntimeEnvironment.getApplication()).setLooper(Looper.getMainLooper()).build();
        timeline.setMediaItems(Arrays.asList(item("vk-audio:41_9"), item("vk-audio:41_10")));
        player = new SyntheticPlayer(timeline);
        errors = new AudioSourceErrorTracker();
        session = new AtomicLong(1);
        authorized = new AtomicBoolean(true);
        recovery = new AudioHttpRecovery(player, new Handler(Looper.getMainLooper()), errors,
                authorized::get, session::get);
    }

    @After public void cleanup() {
        recovery.close();
        timeline.release();
        shadowOf(Looper.getMainLooper()).idle();
    }

    @Test public void currentSource404RetriesOnlyOnceAndPreservesQueueAndPosition() {
        timeline.setRepeatMode(Player.REPEAT_MODE_ALL);
        timeline.setShuffleModeEnabled(true);
        timeline.setPauseAtEndOfMediaItems(true);
        fail("vk-audio:41_9", http(404));
        shadowOf(Looper.getMainLooper()).idle();
        assertEquals(1, player.prepareCount);
        assertEquals(27_000, player.getCurrentPosition());
        assertEquals(2, player.getMediaItemCount());
        assertEquals("vk-audio:41_9", player.getCurrentMediaItem().mediaId);
        assertEquals(Player.REPEAT_MODE_ALL, timeline.getRepeatMode());
        assertTrue(timeline.getShuffleModeEnabled());
        assertTrue(timeline.getPauseAtEndOfMediaItems());
        fail("vk-audio:41_9", http(404));
        shadowOf(Looper.getMainLooper()).idle();
        assertEquals(1, player.prepareCount);
    }

    @Test public void hlsManifest403CanRefreshTheCurrentSource() {
        fail("vk-audio:41_9", http(403, "https://synthetic.invalid/master.m3u8", 0, -1));
        shadowOf(Looper.getMainLooper()).idle();
        assertEquals(1, player.prepareCount);
        assertEquals(27_000, player.getCurrentPosition());
        assertEquals("vk-audio:41_9", player.getCurrentMediaItem().mediaId);
        assertEquals(2, player.getMediaItemCount());
    }

    @Test public void hlsSegment403WithByteRangeCanRefreshTheCurrentSource() {
        fail("vk-audio:41_9", http(403, "https://synthetic.invalid/segment.aac", 8192, 4096));
        shadowOf(Looper.getMainLooper()).idle();
        assertEquals(1, player.prepareCount);
        assertEquals(27_000, player.getCurrentPosition());
        assertEquals("vk-audio:41_9", player.getCurrentMediaItem().mediaId);
    }

    @Test public void recoverableHttpStatusesShareOneAttemptBudget() {
        fail("vk-audio:41_9", http(403));
        shadowOf(Looper.getMainLooper()).idle();
        fail("vk-audio:41_9", http(404));
        shadowOf(Looper.getMainLooper()).idle();
        assertEquals(1, player.prepareCount);

        recovery.onMediaItemTransition(item("vk-audio:41_9"), Player.MEDIA_ITEM_TRANSITION_REASON_SEEK);
        fail("vk-audio:41_9", http(404));
        shadowOf(Looper.getMainLooper()).idle();
        fail("vk-audio:41_9", http(403));
        shadowOf(Looper.getMainLooper()).idle();
        assertEquals(2, player.prepareCount);
    }

    @Test public void recovery403IsCancelledOnPauseOrSessionChange() {
        fail("vk-audio:41_9", http(403));
        player.ready = false;
        recovery.onPlayWhenReadyChanged(false, Player.PLAY_WHEN_READY_CHANGE_REASON_USER_REQUEST);
        shadowOf(Looper.getMainLooper()).idle();
        assertEquals(0, player.prepareCount);

        player.ready = true;
        recovery.onMediaItemTransition(item("vk-audio:41_9"), Player.MEDIA_ITEM_TRANSITION_REASON_SEEK);
        fail("vk-audio:41_9", http(403));
        session.incrementAndGet();
        shadowOf(Looper.getMainLooper()).idle();
        assertEquals(0, player.prepareCount);
    }

    @Test public void nextSourceAndDuplicateIdCannotTriggerCurrentRecovery() {
        fail("vk-audio:41_10", http(404));
        fail("vk-audio:41_10", http(403, "https://synthetic.invalid/next.m3u8", 0, -1));
        shadowOf(Looper.getMainLooper()).idle();
        assertEquals(0, player.prepareCount);
        timeline.setMediaItems(Arrays.asList(item("vk-audio:41_9"), item("vk-audio:41_9")));
        fail("vk-audio:41_9", http(404));
        fail("vk-audio:41_9", http(403));
        shadowOf(Looper.getMainLooper()).idle();
        assertEquals(0, player.prepareCount);
    }

    @Test public void unknownExceptionAndOtherStatusCodesNeverRetry() {
        HttpDataSource.InvalidResponseCodeException original = http(404);
        errors.record("vk-audio:41_9", source, 1, original);
        player.error = playback(http(404)); // same status, different throwable identity
        recovery.onPlayerError(player.error);
        shadowOf(Looper.getMainLooper()).idle();
        fail("vk-audio:41_9", http(401));
        fail("vk-audio:41_9", http(416, "https://synthetic.invalid/track.mp3", 5000, 100));
        fail("vk-audio:41_9", http(429));
        fail("vk-audio:41_9", http(500));
        fail("vk-audio:41_9", http(503));
        shadowOf(Looper.getMainLooper()).idle();
        assertEquals(0, player.prepareCount);
    }

    @Test public void pauseAndPositionChangesCancelPendingRecovery() {
        fail("vk-audio:41_9", http(404));
        player.ready = false;
        recovery.onPlayWhenReadyChanged(false, Player.PLAY_WHEN_READY_CHANGE_REASON_USER_REQUEST);
        shadowOf(Looper.getMainLooper()).idle();
        assertEquals(0, player.prepareCount);
        // Start a fresh visit, then change position before the deferred task.
        recovery.onMediaItemTransition(item("vk-audio:41_10"), Player.MEDIA_ITEM_TRANSITION_REASON_SEEK);
        recovery.onMediaItemTransition(item("vk-audio:41_9"), Player.MEDIA_ITEM_TRANSITION_REASON_SEEK);
        player.ready = true;
        fail("vk-audio:41_9", http(404));
        player.position++;
        shadowOf(Looper.getMainLooper()).idle();
        assertEquals(0, player.prepareCount);
    }

    @Test public void sessionChangeRevocationAndCloseCancelPendingRecovery() {
        fail("vk-audio:41_9", http(404));
        session.incrementAndGet();
        shadowOf(Looper.getMainLooper()).idle();
        assertEquals(0, player.prepareCount);
        recovery.onMediaItemTransition(item("vk-audio:41_9"), Player.MEDIA_ITEM_TRANSITION_REASON_SEEK);
        fail("vk-audio:41_9", http(404));
        authorized.set(false);
        shadowOf(Looper.getMainLooper()).idle();
        assertEquals(0, player.prepareCount);
        authorized.set(true);
        recovery.onMediaItemTransition(item("vk-audio:41_9"), Player.MEDIA_ITEM_TRANSITION_REASON_SEEK);
        fail("vk-audio:41_9", http(404));
        recovery.close();
        shadowOf(Looper.getMainLooper()).idle();
        assertEquals(0, player.prepareCount);
    }

    @Test public void replacingQueueWithSameMediaIdCancelsDeferredRecovery() {
        fail("vk-audio:41_9", http(404));
        timeline.setMediaItems(Arrays.asList(item("vk-audio:41_9"), item("vk-audio:41_10")));
        shadowOf(Looper.getMainLooper()).idle();
        assertEquals(0, player.prepareCount);
    }

    @Test public void ambiguousExceptionObjectCannotBeAttributed() {
        HttpDataSource.InvalidResponseCodeException same = http(404);
        errors.record("vk-audio:41_9", source, 1, same);
        errors.record("vk-audio:41_10", new AudioSourceErrorTracker.SourceKey(), 1, same);
        player.error = playback(same);
        recovery.onPlayerError(player.error);
        shadowOf(Looper.getMainLooper()).idle();
        assertEquals(0, player.prepareCount);
    }

    private void fail(String id, HttpDataSource.InvalidResponseCodeException cause) {
        errors.record(id, source, session.get(), cause);
        player.error = playback(cause);
        recovery.onPlayerError(player.error);
    }
    private static PlaybackException playback(Throwable cause) {
        return new PlaybackException("synthetic", cause, PlaybackException.ERROR_CODE_IO_BAD_HTTP_STATUS);
    }
    private static HttpDataSource.InvalidResponseCodeException http(int code) {
        return http(code, "https://synthetic.invalid/", 0, -1);
    }
    private static HttpDataSource.InvalidResponseCodeException http(int code, String url, long position, long length) {
        DataSpec spec = new DataSpec.Builder().setUri(Uri.parse(url)).setPosition(position).setLength(length).build();
        return new HttpDataSource.InvalidResponseCodeException(code, "synthetic", null,
                Collections.emptyMap(), spec, new byte[0]);
    }
    private static MediaItem item(String id) {
        return new MediaItem.Builder().setMediaId(id).setUri("content://synthetic.audio/" + id.hashCode()).build();
    }

    private static final class SyntheticPlayer extends ForwardingPlayer {
        boolean ready = true;
        long position = 27_000;
        int prepareCount;
        PlaybackException error;
        SyntheticPlayer(Player wrapped) { super(wrapped); }
        @Override public boolean getPlayWhenReady() { return ready; }
        @Override public long getCurrentPosition() { return position; }
        @Override public int getPlaybackState() { return Player.STATE_IDLE; }
        @Override public PlaybackException getPlayerError() { return error; }
        @Override public void prepare() { prepareCount++; }
    }
}
