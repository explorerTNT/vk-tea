package com.vktea.audio;

import static org.junit.Assert.*;
import static org.robolectric.Shadows.shadowOf;

import android.os.Handler;
import android.os.Looper;
import androidx.media3.common.MediaItem;
import androidx.media3.common.MediaMetadata;
import androidx.media3.common.util.UnstableApi;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;
import org.robolectric.annotation.LooperMode;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

@UnstableApi
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 28)
@LooperMode(LooperMode.Mode.PAUSED)
public class AudioBatchQueueTest {
    private Fake backend;
    private AudioBatchQueue queue;

    @Before public void setup() {
        backend = new Fake();
        queue = new AudioBatchQueue(backend, new Handler(Looper.getMainLooper()));
    }
    private static MediaItem item(int id) {
        return new MediaItem.Builder().setMediaId("vk-audio:41_" + id)
                .setMediaMetadata(new MediaMetadata.Builder().setTitle("Track " + id).setIsPlayable(true).build()).build();
    }
    private void idle() { shadowOf(Looper.getMainLooper()).idle(); }

    @Test public void sequentiallySkipsSavedAndDuplicatesThenRunsNext() {
        backend.saved.add(item(1).mediaId);
        assertTrue(queue.start(Arrays.asList(item(1), item(2), item(2), item(3)), 1));
        idle();
        assertEquals(Collections.singletonList(item(2).mediaId), backend.started);
        assertEquals(3, queue.snapshot().total);
        assertEquals(1, queue.snapshot().skipped);
        backend.complete(true); idle();
        assertEquals(Arrays.asList(item(2).mediaId, item(3).mediaId), backend.started);
        backend.complete(true); idle();
        AudioBatchQueue.Snapshot done = queue.snapshot();
        assertEquals(AudioBatchQueue.Status.COMPLETED, done.status);
        assertEquals(3, done.processed); assertEquals(2, done.saved); assertEquals(1, done.skipped);
    }

    @Test public void cancelWaitsForOwnedJobAndDoesNotStartNext() {
        assertTrue(queue.start(Arrays.asList(item(1), item(2)), 1)); idle();
        queue.cancel();
        assertEquals(AudioBatchQueue.Status.CANCELLING, queue.snapshot().status);
        assertEquals(1, backend.cancels);
        assertFalse(queue.start(Collections.singletonList(item(2)), 1));
        backend.complete(false); idle();
        assertEquals(AudioBatchQueue.Status.CANCELLED, queue.snapshot().status);
        assertEquals(Collections.singletonList(item(1).mediaId), backend.started);
    }

    @Test public void competingSingleTrackIsNotCancelledOrRetried() {
        backend.status = AudioBatchQueue.StartStatus.BUSY;
        assertTrue(queue.start(Collections.singletonList(item(1)), 1)); idle();
        assertEquals(AudioBatchQueue.Status.FAILED, queue.snapshot().status);
        queue.cancel(); idle();
        assertEquals(0, backend.cancels);
        assertEquals(1, backend.started.size());
    }

    @Test public void changeOfAccountInvalidatesAndLateCallbackCannotResume() {
        assertTrue(queue.start(Arrays.asList(item(1), item(2)), 1)); idle();
        backend.session = 2;
        queue.sessionChanged();
        assertEquals(AudioBatchQueue.Status.SESSION_CHANGED, queue.snapshot().status);
        assertEquals("", queue.snapshot().currentTitle);
        assertEquals(1, backend.cancels);
        backend.complete(true); idle();
        assertEquals(1, backend.started.size());
        assertEquals(0, queue.snapshot().saved);
    }

    @Test public void sessionChangeClearsTerminalProgressButSameSessionRetainsIt() {
        assertTrue(queue.start(Collections.singletonList(item(1)), 1)); idle();
        backend.complete(true); idle();
        assertEquals(AudioBatchQueue.Status.COMPLETED, queue.snapshot().status);
        queue.sessionChanged();
        assertEquals(1, queue.snapshot().saved);
        backend.session = 2;
        queue.sessionChanged();
        AudioBatchQueue.Snapshot reset = queue.snapshot();
        assertEquals(AudioBatchQueue.Status.IDLE, reset.status);
        assertEquals(0, reset.total);
        assertEquals(0, reset.processed);
        assertEquals(0, reset.saved);
        assertEquals(0, reset.skipped);
        assertEquals(0, reset.failed);
        assertEquals("", reset.currentTitle);
        assertEquals("", reset.message);
    }

    @Test public void sessionChangeClearsProgressOfAnInterruptedBatch() {
        assertTrue(queue.start(Arrays.asList(item(1), item(2)), 1)); idle();
        backend.complete(true); idle();
        assertEquals(1, queue.snapshot().saved);
        queue.sessionChanged();
        assertEquals(1, queue.snapshot().saved);
        backend.session = 2;
        queue.sessionChanged();
        assertEquals(AudioBatchQueue.Status.SESSION_CHANGED, queue.snapshot().status);
        assertEquals(0, queue.snapshot().total);
        assertEquals(0, queue.snapshot().processed);
        assertEquals(0, queue.snapshot().saved);
        assertEquals(1, backend.cancels);
    }

    @Test public void sessionRaceAfterStartCancelsOnlyNewlyOwnedRequest() {
        backend.switchDuringStart = true;
        assertTrue(queue.start(Arrays.asList(item(1), item(2)), 1)); idle();
        assertEquals(AudioBatchQueue.Status.SESSION_CHANGED, queue.snapshot().status);
        assertEquals(1, backend.cancels);
        assertEquals(1, backend.started.size());
    }

    @Test public void spaceIsCheckedBeforeEveryUncachedItem() {
        assertTrue(queue.start(Arrays.asList(item(1), item(2)), 1)); idle();
        backend.free = 0;
        backend.complete(true); idle();
        assertEquals(AudioBatchQueue.Status.FAILED, queue.snapshot().status);
        assertEquals(1, queue.snapshot().saved);
        assertEquals(1, queue.snapshot().failed);
        assertEquals(Collections.singletonList(item(1).mediaId), backend.started);
    }

    @Test public void atomicAlreadySavedRaceIsSkippedAndRestartPreservesEntries() {
        backend.status = AudioBatchQueue.StartStatus.ALREADY_SAVED;
        assertTrue(queue.start(Collections.singletonList(item(1)), 1)); idle();
        assertEquals(AudioBatchQueue.Status.COMPLETED, queue.snapshot().status);
        assertEquals(1, queue.snapshot().skipped);
        backend.saved.add(item(1).mediaId);
        backend.status = AudioBatchQueue.StartStatus.STARTED;
        assertTrue(queue.start(Arrays.asList(item(1), item(2)), 1)); idle();
        assertEquals(1, queue.snapshot().skipped);
        assertEquals(Arrays.asList(item(1).mediaId, item(2).mediaId), backend.started);
    }

    @Test public void failureStopsRemainingAndReportsOnlySanitizedMessage() {
        assertTrue(queue.start(Arrays.asList(item(1), item(2)), 1)); idle();
        backend.completion.complete(false, "Сеть недоступна"); idle();
        assertEquals(AudioBatchQueue.Status.FAILED, queue.snapshot().status);
        assertEquals("Сеть недоступна", queue.snapshot().message);
        assertEquals(1, queue.snapshot().processed);
        assertEquals(1, backend.started.size());
    }

    @Test public void synchronousCompletionAndListenerCancellationAreSafe() {
        backend.synchronous = true;
        queue.addListener(state -> { if (state.saved == 1 && state.status == AudioBatchQueue.Status.RUNNING) queue.cancel(); });
        assertTrue(queue.start(Arrays.asList(item(1), item(2)), 1)); idle();
        assertEquals(AudioBatchQueue.Status.CANCELLED, queue.snapshot().status);
        assertEquals(1, queue.snapshot().saved);
        assertEquals(1, backend.started.size());
    }

    @Test public void reentrantListenerCannotDeliverAnOlderStateAfterCancellation() {
        List<AudioBatchQueue.Status> observed = new ArrayList<>();
        queue.addListener(state -> {
            if (state.status == AudioBatchQueue.Status.RUNNING) queue.cancel();
        });
        queue.addListener(state -> observed.add(state.status));
        assertTrue(queue.start(Collections.singletonList(item(1)), 1));
        idle();
        assertEquals(Collections.singletonList(AudioBatchQueue.Status.CANCELLED), observed);
        assertEquals(AudioBatchQueue.Status.CANCELLED, queue.snapshot().status);
        assertTrue(backend.started.isEmpty());
    }

    @Test public void boundsSessionAndUnavailableInput() {
        assertFalse(queue.start(Collections.emptyList(), 1));
        assertFalse(queue.start(Collections.nCopies(AudioBatchQueue.MAX_ITEMS + 1, item(1)), 1));
        assertFalse(queue.start(Collections.singletonList(item(1)), 2));
        MediaItem unavailable = item(1).buildUpon().setMediaMetadata(new MediaMetadata.Builder().setIsPlayable(false).build()).build();
        assertTrue(queue.start(Arrays.asList(unavailable, new MediaItem.Builder().setMediaId("not-vk").build()), 1)); idle();
        assertEquals(AudioBatchQueue.Status.COMPLETED, queue.snapshot().status);
        assertEquals(2, queue.snapshot().skipped);
        assertTrue(backend.started.isEmpty());
    }

    private static final class Fake implements AudioBatchQueue.Backend {
        long session = 1, free = 1024L * 1024 * 1024;
        boolean synchronous, switchDuringStart;
        int cancels;
        final Set<String> saved = new HashSet<>();
        final List<String> started = new ArrayList<>();
        AudioBatchQueue.StartStatus status = AudioBatchQueue.StartStatus.STARTED;
        AudioBatchQueue.Completion completion;
        @Override public long session() { return session; }
        @Override public boolean authorized() { return true; }
        @Override public long freeBytes() { return free; }
        @Override public boolean isSaved(String id) { return saved.contains(id); }
        @Override public AudioBatchQueue.StartResult start(MediaItem item, long expected, AudioBatchQueue.Completion callback) {
            started.add(item.mediaId);
            if (status != AudioBatchQueue.StartStatus.STARTED) return new AudioBatchQueue.StartResult(status, null);
            completion = callback;
            if (switchDuringStart) session++;
            if (synchronous) callback.complete(true, "");
            return new AudioBatchQueue.StartResult(status, () -> cancels++);
        }
        @Override public String text(int resource) { return "error " + resource; }
        void complete(boolean success) { completion.complete(success, "synthetic"); }
    }
}
