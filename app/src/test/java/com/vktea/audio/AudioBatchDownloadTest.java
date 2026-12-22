package com.vktea.audio;

import static org.junit.Assert.*;

import android.content.Context;

import androidx.media3.common.MediaItem;
import androidx.media3.common.MediaMetadata;
import androidx.media3.common.util.UnstableApi;

import com.vktea.auth.Session;

import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.annotation.Config;
import org.robolectric.annotation.LooperMode;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.concurrent.Executor;

@RunWith(RobolectricTestRunner.class)
@Config(sdk = 28)
@LooperMode(LooperMode.Mode.PAUSED)
@androidx.annotation.OptIn(markerClass = UnstableApi.class)
public class AudioBatchDownloadTest {
    private Context app;
    private Manual main, checker;
    private FakeBackend backend;
    private AudioBatchDownload.Engine engine;

    @Before public void setup() {
        app = RuntimeEnvironment.getApplication();
        com.vktea.pin.PinGuard.unlock();
        Session.save(app, "synthetic-token", "41");
        main = new Manual(); checker = new Manual(); backend = new FakeBackend();
        engine = new AudioBatchDownload.Engine(backend, checker, main);
    }
    @After public void close() {
        engine.cancel(Session.generation());
        app.getSharedPreferences("session", Context.MODE_PRIVATE).edit().clear().commit();
    }

    @Test public void sequentialQueueSkipsSavedAndDoesNotPersistPrivateUrls() {
        backend.saved.add("vk-audio:1_1");
        assertEquals(AudioBatchDownload.StartResult.STARTED,
                engine.start(app, Arrays.asList(item(1), item(2), item(2), item(3)), Session.generation()));
        assertEquals(3, engine.state().total);
        main.one(); checker.one(); main.one(); // first already saved
        assertEquals(AudioBatchDownload.EntryStatus.ALREADY_SAVED, engine.state().entries.get(0).status);
        main.one(); checker.one(); main.one();
        assertEquals(1, backend.started.size());
        assertEquals("vk-audio:1_2", backend.started.get(0).mediaId);
        assertNull(backend.started.get(0).localConfiguration);
        backend.complete(true, AudioOfflineCache.FailureReason.NONE);
        main.one();
        assertEquals("reservation must survive the gap between tracks", 0, backend.reservationClosed);
        main.one(); checker.one(); main.one();
        assertEquals(2, backend.started.size());
        backend.complete(false, AudioOfflineCache.FailureReason.UNAVAILABLE);
        main.one(); main.one();
        AudioBatchDownload.State state = engine.state();
        assertFalse(state.running); assertEquals(3, state.completed);
        assertEquals(1, state.saved); assertEquals(1, state.alreadySaved); assertEquals(1, state.failed);
        assertEquals(1, backend.reservationClosed);
        assertEquals("Аудиозапись недоступна", state.entries.get(2).error);
    }

    @Test public void activeQueueAppendsDistinctTracksAndCancelsOnlySelectedItem() {
        long session = Session.generation();
        assertEquals(AudioBatchDownload.StartResult.STARTED, engine.start(app, Arrays.asList(item(1)), session));
        main.one(); checker.one(); main.one();
        assertEquals(AudioBatchDownload.StartResult.QUEUED, engine.start(app, Arrays.asList(item(2), item(3), item(2)), session));
        assertEquals(AudioBatchDownload.StartResult.DUPLICATE, engine.start(app, Arrays.asList(item(1), item(2)), session));
        assertEquals(1, backend.started.size());
        engine.cancelItem("vk-audio:1_2", session);
        assertEquals(AudioBatchDownload.EntryStatus.CANCELLED, engine.state().entries.get(1).status);
        assertEquals(AudioBatchDownload.StartResult.QUEUED, engine.start(app, Arrays.asList(item(2)), session));
        engine.cancelItem("vk-audio:1_1", session);
        assertEquals(1, backend.cancelCalls);
        backend.complete(false, AudioOfflineCache.FailureReason.CANCELLED);
        main.one(); main.one(); checker.one(); main.one();
        assertEquals(2, backend.started.size());
        assertEquals("vk-audio:1_3", backend.started.get(1).mediaId);
        assertTrue(engine.state().running);
    }

    @Test public void pinEpochInvalidatesQueueAndLateResultCannotContinue() throws Exception {
        engine.start(app, Arrays.asList(item(1), item(2)), Session.generation());
        main.one(); checker.one(); main.one();
        java.lang.reflect.Method lock = com.vktea.pin.PinGuard.class.getDeclaredMethod("lockNow");
        lock.setAccessible(true);
        lock.invoke(null);
        engine.pinStateChanged();
        assertEquals(0, engine.state().total);
        assertEquals(1, backend.cancelCalls);
        assertEquals(1, backend.reservationClosed);
        backend.complete(true, AudioOfflineCache.FailureReason.NONE);
        main.one();
        assertEquals(1, backend.started.size());
        assertEquals(0, engine.state().total);
        com.vktea.pin.PinGuard.unlock();
    }

    @Test public void synchronousBusyStopsTheQueueWithoutCancellingForeignJob() {
        backend.syncReason = AudioOfflineCache.FailureReason.BUSY;
        assertEquals(AudioBatchDownload.StartResult.STARTED, engine.start(app, Arrays.asList(item(1), item(2)), Session.generation()));
        main.one(); checker.one(); main.one(); main.one();
        AudioBatchDownload.State state = engine.state();
        assertFalse(state.running); assertEquals(1, state.failed); assertEquals(1, state.cancelled);
        assertEquals(1, backend.reservationClosed);
        assertEquals("Хранилище занято", state.entries.get(0).error);
        assertEquals(1, backend.started.size()); assertEquals(0, backend.cancelCalls);
    }

    @Test public void cacheFullRateLimitAndAccountDenialStopWithoutRequestingRemainingTracks() {
        for (AudioOfflineCache.FailureReason reason : new AudioOfflineCache.FailureReason[]{
                AudioOfflineCache.FailureReason.STORAGE_FULL, AudioOfflineCache.FailureReason.RATE_LIMITED,
                AudioOfflineCache.FailureReason.AUTH, AudioOfflineCache.FailureReason.ACCESS,
                AudioOfflineCache.FailureReason.NETWORK}) {
            backend = new FakeBackend(); engine = new AudioBatchDownload.Engine(backend, checker, main);
            assertEquals(AudioBatchDownload.StartResult.STARTED, engine.start(app, Arrays.asList(item(1), item(2)), Session.generation()));
            main.one(); checker.one(); main.one(); backend.complete(false, reason); main.one();
            assertFalse(engine.state().running); assertEquals(1, engine.state().failed);
            assertEquals(1, engine.state().cancelled); assertEquals(1, backend.started.size());
        }
    }

    @Test public void cancellationWhileCheckingDoesNotStartOrCancelAnyDownload() {
        engine.start(app, Arrays.asList(item(1), item(2)), Session.generation());
        main.one();
        engine.cancel(Session.generation());
        assertFalse(engine.state().running); assertEquals(2, engine.state().cancelled);
        assertEquals(1, backend.reservationClosed);
        checker.one(); main.one();
        assertTrue(backend.started.isEmpty()); assertEquals(0, backend.cancelCalls);
    }

    @Test public void cancellationUsesOnlyItsOwnHandleAndWaitsForCompletion() {
        engine.start(app, Arrays.asList(item(1), item(2)), Session.generation());
        main.one(); checker.one(); main.one();
        engine.cancel(Session.generation());
        assertEquals(1, backend.cancelCalls); assertTrue(engine.state().running);
        assertEquals(0, backend.reservationClosed);
        backend.complete(false, AudioOfflineCache.FailureReason.CANCELLED); main.one();
        assertFalse(engine.state().running); assertEquals(2, engine.state().cancelled);
        assertEquals(1, backend.reservationClosed);
    }

    @Test public void cancellationAfterBackendCompletionPreservesSavedOrFailedResult() {
        for (boolean success : new boolean[]{true, false}) {
            backend = new FakeBackend(); engine = new AudioBatchDownload.Engine(backend, checker, main);
            engine.start(app, Arrays.asList(item(1), item(2)), Session.generation());
            main.one(); checker.one(); main.one();
            backend.complete(success, success ? AudioOfflineCache.FailureReason.NONE : AudioOfflineCache.FailureReason.NETWORK);
            engine.cancel(Session.generation());
            main.one();
            AudioBatchDownload.State state = engine.state();
            assertFalse(state.running); assertEquals(1, state.cancelled);
            assertEquals(success ? AudioBatchDownload.EntryStatus.SAVED : AudioBatchDownload.EntryStatus.FAILED,
                    state.entries.get(0).status);
            assertEquals(success ? "" : "Не удалось подключиться к сети", state.entries.get(0).error);
        }
    }

    @Test public void synchronousFailureOrThrowIsNotRecursiveAndDoesNotLeakText() {
        backend.syncReason = AudioOfflineCache.FailureReason.UNAVAILABLE;
        engine.start(app, Arrays.asList(item(1), item(2)), Session.generation());
        main.one(); checker.one(); main.one();
        assertEquals(1, backend.started.size()); // synchronous callback only enqueued a continuation
        main.one(); main.one(); checker.one(); main.one(); main.one(); main.one();
        assertFalse(engine.state().running); assertEquals(2, engine.state().failed);

        backend = new FakeBackend(); backend.throwStart = true;
        engine = new AudioBatchDownload.Engine(backend, checker, main);
        engine.start(app, Arrays.asList(item(3)), Session.generation());
        main.one(); checker.one(); main.one(); main.one();
        assertFalse(engine.state().running);
        assertEquals("Не удалось сохранить аудиозапись", engine.state().entries.get(0).error);
    }

    @Test public void sessionChangeImmediatelyHidesStateAndIgnoresLateCallback() {
        engine.start(app, Arrays.asList(item(1), item(2)), Session.generation());
        main.one(); checker.one(); main.one();
        List<AudioBatchDownload.State> existing = new ArrayList<>();
        engine.observe(existing::add);
        Session.save(app, "different-synthetic-token", "42");
        assertEquals(0, engine.state().total); assertEquals(1, backend.cancelCalls);
        assertEquals(1, backend.reservationClosed);
        assertEquals(0, existing.get(existing.size() - 1).total);
        List<AudioBatchDownload.State> observations = new ArrayList<>();
        engine.observe(observations::add);
        assertEquals(0, observations.get(0).total);
        backend.complete(true, AudioOfflineCache.FailureReason.NONE); main.one();
        assertEquals(0, engine.state().total);
    }

    @Test public void listenerCanChangeSessionDuringDeliveryWithoutLaunchingStaleWork() {
        engine.observe(state -> {
            assertFalse("listeners must not run under Session lock", Thread.holdsLock(Session.class));
            if (!state.entries.isEmpty() && state.entries.get(0).status == AudioBatchDownload.EntryStatus.DOWNLOADING) {
                Session.save(app, "different-synthetic-token", "42");
                assertEquals(0, engine.state().total);
            }
        });
        engine.start(app, Arrays.asList(item(1)), Session.generation());
        main.one();
        assertEquals(0, engine.state().total);
        assertTrue(checker.tasks.isEmpty()); assertTrue(backend.started.isEmpty());
    }

    @Test public void sessionChangedWhileSavedCheckRunsDoesNotStartTrackInNewAccount() {
        engine.start(app, Arrays.asList(item(1)), Session.generation());
        main.one(); checker.one();
        Session.save(app, "different-synthetic-token", "42");
        main.one();
        assertTrue(backend.started.isEmpty()); assertEquals(0, engine.state().total);
    }

    @Test public void limitsDuplicatesAndOldConfirmationAreChecked() {
        List<MediaItem> tooMany = new ArrayList<>();
        for (int i = 1; i <= AudioBatchDownload.MAX_ITEMS + 1; i++) tooMany.add(item(i));
        assertEquals(AudioBatchDownload.StartResult.TOO_MANY, engine.start(app, tooMany, Session.generation()));
        assertEquals(AudioBatchDownload.StartResult.EMPTY, engine.start(app, Arrays.asList(new MediaItem.Builder().setMediaId("local").build()), Session.generation()));
        long old = Session.generation();
        Session.save(app, "new-synthetic-token", "41");
        assertEquals(AudioBatchDownload.StartResult.AUTH, engine.start(app, Arrays.asList(item(1)), old));
        assertTrue(backend.started.isEmpty());
    }

    @Test public void occupiedCacheRefusesBatchWithoutStartingAnyTrack() {
        backend.refuseReservation = true;
        assertEquals(AudioBatchDownload.StartResult.BUSY,
                engine.start(app, Arrays.asList(item(1)), Session.generation()));
        assertFalse(engine.state().running);
        assertTrue(backend.started.isEmpty());
        assertEquals(0, backend.reservationClosed);
    }

    private static MediaItem item(int id) {
        return new MediaItem.Builder().setMediaId("vk-audio:1_" + id)
                .setUri("https://synthetic.invalid/secret?token=synthetic")
                .setMediaMetadata(new MediaMetadata.Builder().setTitle("Track " + id).setArtist("Artist").build()).build();
    }

    private static final class Manual implements Executor {
        final ArrayDeque<Runnable> tasks = new ArrayDeque<>();
        @Override public void execute(Runnable task) { tasks.add(task); }
        void one() { assertFalse("expected task", tasks.isEmpty()); tasks.remove().run(); }
    }
    private static final class FakeBackend implements AudioBatchDownload.Backend {
        final Set<String> saved = new HashSet<>();
        final List<MediaItem> started = new ArrayList<>();
        AudioBatchDownload.Finished pending;
        AudioOfflineCache.FailureReason syncReason;
        boolean throwStart;
        int cancelCalls, reservationClosed;
        boolean reserved, refuseReservation;
        @Override public AudioBatchDownload.Reservation reserve(Context app, long generation) {
            if (refuseReservation || reserved) return null;
            reserved = true;
            return () -> { if (reserved) { reserved = false; reservationClosed++; } };
        }
        @Override public boolean isSaved(Context app, String id) { return saved.contains(id); }
        @Override public AudioBatchDownload.Handle start(Context app, MediaItem item, AudioBatchDownload.Reservation reservation,
                                                         AudioBatchDownload.Finished callback) {
            assertTrue("batch must keep its reservation", reserved);
            started.add(item);
            if (throwStart) throw new IllegalStateException("synthetic secret and URL");
            if (syncReason != null) { callback.complete(false, syncReason); return null; }
            pending = callback;
            return () -> cancelCalls++;
        }
        void complete(boolean success, AudioOfflineCache.FailureReason reason) {
            assertNotNull(pending); AudioBatchDownload.Finished callback = pending; pending = null;
            callback.complete(success, reason);
        }
    }
}
