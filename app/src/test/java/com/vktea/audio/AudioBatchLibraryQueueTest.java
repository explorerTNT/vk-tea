package com.vktea.audio;

import static org.junit.Assert.*;
import static org.robolectric.Shadows.shadowOf;

import android.os.Handler;
import android.os.Looper;
import androidx.media3.common.MediaItem;
import androidx.media3.common.util.UnstableApi;
import com.vktea.audio.catalog.VkAudioTrack;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;
import org.robolectric.annotation.LooperMode;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

@UnstableApi
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 28)
@LooperMode(LooperMode.Mode.PAUSED)
public class AudioBatchLibraryQueueTest {
    private Fake backend;
    private AudioBatchQueue queue;
    @Before public void setup() { backend = new Fake(); queue = new AudioBatchQueue(backend, new Handler(Looper.getMainLooper())); }
    private void idle() { shadowOf(Looper.getMainLooper()).idle(); }
    private static VkAudioTrack track(int id) { return new VkAudioTrack(id, 41, "artist", "track", 1, "", "key", true); }

    @Test public void streamsMoreThanThousandRowsWithoutCollectingWholeLibrary() {
        backend.loader = (offset, callback) -> {
            int count = Math.min(AudioBatchQueue.LIBRARY_PAGE_SIZE, 1201 - offset);
            List<VkAudioTrack> items = new ArrayList<>();
            for (int i = 0; i < count; i++) items.add(track(offset + i + 1));
            callback.success(new AudioBatchQueue.LibraryPage(1201, count, items, true));
        };
        assertTrue(queue.startLibrary(1));
        assertFalse(queue.snapshot().totalKnown);
        idle();
        assertEquals(AudioBatchQueue.Status.COMPLETED, queue.snapshot().status);
        assertTrue(queue.snapshot().libraryMode);
        assertTrue(queue.snapshot().totalKnown);
        assertEquals(1201, queue.snapshot().total);
        assertEquals(1201, queue.snapshot().processed);
        assertEquals(1201, queue.snapshot().skipped);
        assertEquals(java.util.Arrays.asList(0,200,400,600,800,1000,1200), backend.offsets);
        assertEquals(1, backend.opened); assertEquals(1, backend.closed);
    }

    @Test public void rawMalformedRowsAreSkippedAndOffsetUsesConsumedCount() {
        backend.loader = (offset, callback) -> {
            if (offset == 0) callback.success(new AudioBatchQueue.LibraryPage(201, 200, Collections.singletonList(track(1)), true));
            else callback.success(new AudioBatchQueue.LibraryPage(201, 1, Collections.singletonList(track(2)), true));
        };
        assertTrue(queue.startLibrary(1)); idle();
        assertEquals(java.util.Arrays.asList(0, 200), backend.offsets);
        assertEquals(AudioBatchQueue.Status.COMPLETED, queue.snapshot().status);
        assertEquals(201, queue.snapshot().processed); assertEquals(201, queue.snapshot().skipped);
    }

    @Test public void zeroRowsBeforeKnownEndAndPageFailureAreNotSuccess() {
        backend.loader = (offset, callback) -> callback.success(new AudioBatchQueue.LibraryPage(7, 0, Collections.emptyList(), true));
        assertTrue(queue.startLibrary(1)); idle();
        assertEquals(AudioBatchQueue.Status.FAILED, queue.snapshot().status);
        assertEquals(1, backend.closed);
        backend.loader = (offset, callback) -> callback.error();
        assertTrue(queue.startLibrary(1)); idle();
        assertEquals(AudioBatchQueue.Status.FAILED, queue.snapshot().status);
        assertEquals(2, backend.closed);
    }

    @Test public void rowsPastServerTotalAreNotReportedAsComplete() {
        backend.loader = (offset, callback) -> callback.success(new AudioBatchQueue.LibraryPage(0, 1, Collections.singletonList(track(1)), true));
        assertTrue(queue.startLibrary(1)); idle();
        assertEquals(AudioBatchQueue.Status.FAILED, queue.snapshot().status);
        assertEquals(0, queue.snapshot().processed);
        assertEquals(1, backend.closed);
    }

    @Test public void unknownTotalKeepsPagingFullPagesUntilShortPage() {
        backend.loader = (offset, callback) -> {
            int count = offset == 0 ? 200 : 1;
            List<VkAudioTrack> items = new ArrayList<>();
            for (int i = 0; i < count; i++) items.add(track(offset + i + 1));
            callback.success(new AudioBatchQueue.LibraryPage(0, count, items, false));
        };
        assertTrue(queue.startLibrary(1)); idle();
        assertEquals(java.util.Arrays.asList(0, 200), backend.offsets);
        assertFalse(queue.snapshot().totalKnown);
        assertEquals(201, queue.snapshot().processed);
        assertEquals(AudioBatchQueue.Status.COMPLETED, queue.snapshot().status);
    }

    @Test public void cancellingPendingPageInvalidatesLateCallbackAndClosesRepository() {
        backend.loader = (offset, callback) -> backend.pending = callback;
        assertTrue(queue.startLibrary(1)); idle();
        assertNotNull(backend.pending);
        queue.cancel();
        assertEquals(AudioBatchQueue.Status.CANCELLED, queue.snapshot().status);
        assertEquals(1, backend.cancelled); assertEquals(1, backend.closed);
        backend.pending.success(new AudioBatchQueue.LibraryPage(1, 1, Collections.singletonList(track(1)), true)); idle();
        assertEquals(AudioBatchQueue.Status.CANCELLED, queue.snapshot().status);
        assertEquals(0, queue.snapshot().processed);
    }

    @Test public void sessionChangeDuringPageCancelsAndIgnoresLateResult() {
        backend.loader = (offset, callback) -> backend.pending = callback;
        assertTrue(queue.startLibrary(1)); idle();
        backend.generation = 2; queue.sessionChanged();
        assertEquals(AudioBatchQueue.Status.SESSION_CHANGED, queue.snapshot().status);
        assertEquals(1, backend.cancelled); assertEquals(1, backend.closed);
        backend.pending.success(new AudioBatchQueue.LibraryPage(1, 1, Collections.singletonList(track(1)), true)); idle();
        assertEquals(0, queue.snapshot().processed);
    }

    @Test public void latePageFromCancelledRunCannotCorruptRestart() {
        backend.loader = (offset, callback) -> backend.pending = callback;
        assertTrue(queue.startLibrary(1)); idle();
        AudioBatchQueue.PageCompletion old = backend.pending;
        queue.cancel();
        backend.loader = (offset, callback) -> callback.success(new AudioBatchQueue.LibraryPage(1, 1, Collections.singletonList(track(2)), true));
        assertTrue(queue.startLibrary(1));
        old.error(); old.success(new AudioBatchQueue.LibraryPage(99, 1, Collections.singletonList(track(1)), true));
        idle();
        assertEquals(AudioBatchQueue.Status.COMPLETED, queue.snapshot().status);
        assertEquals(1, queue.snapshot().total); assertEquals(1, queue.snapshot().processed);
    }

    @Test public void libraryPageWithExplicitUnavailableTrackIsSkipped() {
        backend.saved = false;
        VkAudioTrack unavailable = new VkAudioTrack(1, 41, "", "", 1, "", "", false);
        backend.loader = (offset, callback) -> callback.success(new AudioBatchQueue.LibraryPage(2, 2,
                java.util.Arrays.asList(unavailable, track(2)), true));
        assertTrue(queue.startLibrary(1)); idle();
        assertEquals(AudioBatchQueue.Status.COMPLETED, queue.snapshot().status);
        assertEquals(2, queue.snapshot().processed); assertEquals(1, queue.snapshot().skipped);
        assertEquals(1, queue.snapshot().saved); assertEquals(1, backend.starts);
    }

    @Test public void typedUnavailableSkipsButFailureStopsRemainingTracks() {
        backend.saved = false;
        backend.loader = (offset, callback) -> callback.success(new AudioBatchQueue.LibraryPage(2, 2,
                java.util.Arrays.asList(track(1), track(2)), true));
        backend.unavailableFirst = true;
        assertTrue(queue.startLibrary(1)); idle();
        assertEquals(AudioBatchQueue.Status.COMPLETED, queue.snapshot().status);
        assertEquals(1, queue.snapshot().saved); assertEquals(1, queue.snapshot().skipped);
        backend.unavailableFirst = false; backend.failTrack = true;
        assertTrue(queue.startLibrary(1)); idle();
        assertEquals(AudioBatchQueue.Status.FAILED, queue.snapshot().status);
        assertEquals(1, queue.snapshot().failed); assertEquals(1, queue.snapshot().processed);
    }

    interface Loader { void load(int offset, AudioBatchQueue.PageCompletion callback); }
    private static final class Fake implements AudioBatchQueue.Backend {
        long generation = 1; boolean saved = true, unavailableFirst, failTrack;
        int opened, closed, cancelled, starts;
        final List<Integer> offsets = new ArrayList<>();
        Loader loader;
        AudioBatchQueue.PageCompletion pending;
        @Override public long session() { return generation; }
        @Override public boolean authorized() { return true; }
        @Override public long freeBytes() { return Long.MAX_VALUE; }
        @Override public boolean isSaved(String id) { return saved; }
        @Override public void openLibrary() { opened++; }
        @Override public void closeLibrary() { closed++; }
        @Override public AudioBatchQueue.Request loadLibraryPage(int offset, int count, long generation, AudioBatchQueue.PageCompletion callback) {
            assertEquals(AudioBatchQueue.LIBRARY_PAGE_SIZE, count); offsets.add(offset); loader.load(offset, callback); return () -> cancelled++;
        }
        @Override public AudioBatchQueue.StartResult start(MediaItem item, long generation, AudioBatchQueue.Completion callback) {
            starts++;
            if (unavailableFirst && starts == 1) callback.unavailable();
            else callback.complete(!failTrack, "failure");
            return new AudioBatchQueue.StartResult(AudioBatchQueue.StartStatus.STARTED, () -> cancelled++);
        }
        @Override public String text(int resource) { return "error " + resource; }
    }
}
