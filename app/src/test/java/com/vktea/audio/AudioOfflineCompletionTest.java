package com.vktea.audio;

import static org.junit.Assert.*;
import static org.robolectric.Shadows.shadowOf;

import android.content.Context;
import android.os.Looper;
import androidx.media3.common.MediaItem;
import com.vktea.audio.catalog.VkAudioError;
import com.vktea.audio.catalog.VkAudioPage;
import com.vktea.audio.catalog.VkAudioRepository;
import com.vktea.audio.catalog.VkAudioTrack;
import com.vktea.auth.Session;
import java.lang.reflect.Constructor;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.annotation.Config;
import org.robolectric.annotation.LooperMode;
import org.robolectric.util.ReflectionHelpers;

@RunWith(RobolectricTestRunner.class)
@Config(sdk = 28)
@LooperMode(LooperMode.Mode.PAUSED)
public class AudioOfflineCompletionTest {
    private static final String ACCOUNT = "synthetic-completion-account";
    private static final String FIRST = "vk-audio:41_1";
    private static final String SECOND = "vk-audio:41_2";
    private Context context;
    private final FakeRepository repository = new FakeRepository();

    @Before public void setup() {
        context = RuntimeEnvironment.getApplication();
        com.vktea.pin.PinGuard.unlock();
        context.getSharedPreferences("session", Context.MODE_PRIVATE).edit().clear().commit();
        Session.save(context, "synthetic-token", ACCOUNT);
        AudioOfflineCache.setRepositoryFactoryForTests(ignored -> repository);
    }

    @After public void cleanup() throws Exception {
        AudioOfflineCache.cancelAll();
        AudioOfflineCache.BatchReservation reservation = ReflectionHelpers.getStaticField(AudioOfflineCache.class, "batchReservation");
        if (reservation != null) reservation.close();
        shadowOf(Looper.getMainLooper()).idle();
        AudioOfflineCache.setRepositoryFactoryForTests(null);
        Session.clear(context);
        shadowOf(Looper.getMainLooper()).idle();
        java.util.concurrent.ExecutorService worker = ReflectionHelpers.getStaticField(AudioOfflineCache.class, "WORKER");
        worker.submit(() -> { }).get(5, java.util.concurrent.TimeUnit.SECONDS);
        context.getSharedPreferences("session", Context.MODE_PRIVATE).edit().clear().commit();
    }

    @Test public void completionStartsNextOnlyAfterTransferIsReleased() throws Exception {
        AtomicInteger delivered = new AtomicInteger();
        AtomicReference<AudioOfflineCache.DownloadRequest> next = new AtomicReference<>();
        Object job = syntheticTransfer((success, message) -> {
            assertTrue(success);
            assertEquals(0, (int) ReflectionHelpers.getStaticField(AudioOfflineCache.class, "transfers"));
            next.set(AudioOfflineCache.startDownload(context, item(SECOND), (ok, error) -> { }));
            delivered.incrementAndGet();
        });
        try {
            invokeFinish(job, true, "Сохранено");
            shadowOf(Looper.getMainLooper()).idle();
            assertEquals(0, delivered.get());
            invokeRelease(job);
            shadowOf(Looper.getMainLooper()).idle();
            assertEquals(1, delivered.get());
            assertNotNull(next.get());
            assertEquals(1, repository.lookups.get());
            assertTrue(AudioOfflineCache.isDownloading(SECOND));
        } finally {
            if (next.get() != null) next.get().cancel();
            resetSyntheticTransfer();
        }
    }

    @Test public void cancelledTransferCompletesOnceOnlyAfterCleanup() throws Exception {
        AtomicInteger delivered = new AtomicInteger();
        AtomicReference<AudioOfflineCache.FailureReason> reason = new AtomicReference<>();
        Object job = syntheticTransfer((AudioOfflineCache.DetailedCallback) (success, why, message) -> {
            assertFalse(success); reason.set(why); delivered.incrementAndGet();
        });
        try {
            AudioOfflineCache.cancel(FIRST);
            shadowOf(Looper.getMainLooper()).idle();
            assertEquals(0, delivered.get());
            invokeRelease(job);
            shadowOf(Looper.getMainLooper()).idle();
            assertEquals(1, delivered.get());
            assertEquals(AudioOfflineCache.FailureReason.CANCELLED, reason.get());
        } finally { resetSyntheticTransfer(); }
    }

    @Test public void publishedDirectAudioWinsOverCancellationBeforeCleanup() throws Exception {
        assertPublicationWinsLateCancel(false);
    }

    @Test public void publishedHlsAudioWinsOverCancellationBeforeCleanup() throws Exception {
        assertPublicationWinsLateCancel(true);
    }

    @Test public void pinEpochChangePreventsPublicationOfPendingAudio() throws Exception {
        Object job = syntheticTransfer((success, message) -> { });
        java.io.File dir = java.nio.file.Files.createTempDirectory(context.getCacheDir().toPath(), "synthetic-pin-publish-").toFile();
        java.io.File payload = new java.io.File(dir, "payload.part");
        java.io.File metadata = new java.io.File(dir, "metadata.part");
        java.nio.file.Files.write(payload.toPath(), new byte[]{1});
        java.nio.file.Files.write(metadata.toPath(), new byte[]{2});
        try {
            Method lock = com.vktea.pin.PinGuard.class.getDeclaredMethod("lockNow"); lock.setAccessible(true); lock.invoke(null);
            com.vktea.pin.PinGuard.unlock(); // Epoch remains changed even after unlocking.
            Method publish = AudioOfflineCache.class.getDeclaredMethod("publishAndFinish", job.getClass(),
                    java.io.File.class, java.io.File.class, java.io.File.class, boolean.class);
            publish.setAccessible(true);
            try { publish.invoke(null, job, dir, payload, metadata, false); fail("stale PIN epoch must reject publication"); }
            catch (java.lang.reflect.InvocationTargetException expected) { assertNotNull(expected.getCause()); }
            assertTrue(payload.isFile());
            assertEquals(0, dir.listFiles((parent, name) -> name.endsWith(".audio")).length);
        } finally { resetSyntheticTransfer(); deleteTestTree(dir); }
    }

    @Test public void progressBelongsToActiveJobAndIsHiddenAfterPinEpochChanges() throws Exception {
        Object job = syntheticTransfer((success, message) -> { });
        try {
            Field bytes = job.getClass().getDeclaredField("bytes"); bytes.setAccessible(true); bytes.setLong(job, 50);
            Field total = job.getClass().getDeclaredField("expected"); total.setAccessible(true); total.setLong(job, 100);
            Method report = job.getClass().getDeclaredMethod("report"); report.setAccessible(true); report.invoke(job);
            assertNotNull(AudioOfflineCache.progress());
            assertEquals(500, AudioOfflineCache.progress().permille());
            Method lock = com.vktea.pin.PinGuard.class.getDeclaredMethod("lockNow"); lock.setAccessible(true); lock.invoke(null);
            com.vktea.pin.PinGuard.unlock();
            report.invoke(job);
            assertNull(AudioOfflineCache.progress());
        } finally { resetSyntheticTransfer(); }
    }

    private void assertPublicationWinsLateCancel(boolean hls) throws Exception {
        AtomicInteger delivered = new AtomicInteger();
        AtomicReference<Boolean> saved = new AtomicReference<>();
        Object job = syntheticTransfer((success, message) -> { saved.set(success); delivered.incrementAndGet(); });
        java.io.File dir = java.nio.file.Files.createTempDirectory(context.getCacheDir().toPath(), "synthetic-publish-").toFile();
        java.io.File payload = new java.io.File(dir, "payload.part");
        if (hls) {
            assertTrue(payload.mkdir());
            java.nio.file.Files.write(new java.io.File(payload, "index.m3u8").toPath(), new byte[]{1});
        } else java.nio.file.Files.write(payload.toPath(), new byte[]{1});
        java.io.File metadata = new java.io.File(dir, "metadata.part");
        java.nio.file.Files.write(metadata.toPath(), new byte[]{2});
        try {
            Method publish = AudioOfflineCache.class.getDeclaredMethod("publishAndFinish", job.getClass(),
                    java.io.File.class, java.io.File.class, java.io.File.class, boolean.class);
            publish.setAccessible(true);
            publish.invoke(null, job, dir, payload, metadata, hls);
            assertFalse(AudioOfflineCache.isDownloading(FIRST));
            AudioOfflineCache.cancel(FIRST);
            shadowOf(Looper.getMainLooper()).idle();
            assertEquals(0, delivered.get());
            invokeRelease(job);
            shadowOf(Looper.getMainLooper()).idle();
            assertEquals(1, delivered.get());
            assertEquals(Boolean.TRUE, saved.get());
            String extension = hls ? ".hls" : ".audio";
            assertEquals(1, dir.listFiles((parent, name) -> name.endsWith(extension)).length);
        } finally {
            resetSyntheticTransfer();
            deleteTestTree(dir);
        }
    }

    private static void deleteTestTree(java.io.File file) {
        java.io.File[] children = file.listFiles();
        if (children != null) for (java.io.File child : children) deleteTestTree(child);
        assertTrue(!file.exists() || file.delete());
    }

    @Test public void staleHandleCannotCancelAnotherJobForSameTrack() {
        AudioOfflineCache.DownloadRequest first = AudioOfflineCache.startDownload(context, item(FIRST), (ok, message) -> { });
        assertNotNull(first);
        repository.callback.onError(new VkAudioError(VkAudioError.Kind.INVALID_REQUEST));
        AudioOfflineCache.DownloadRequest second = AudioOfflineCache.startDownload(context, item(FIRST), (ok, message) -> { });
        assertNotNull(second);
        first.cancel();
        assertTrue(AudioOfflineCache.isDownloading(FIRST));
        assertEquals(0, repository.cancels.get());
        second.cancel();
        assertFalse(AudioOfflineCache.isDownloading(FIRST));
        assertEquals(1, repository.cancels.get());
    }

    @Test public void busyRefusalDoesNotGrantHandleOrResetExistingProgress() {
        AudioOfflineCache.DownloadRequest first = AudioOfflineCache.startDownload(context, item(FIRST), (ok, message) -> { });
        assertNotNull(first);
        AudioOfflineCache.Progress existing = AudioOfflineCache.progress();
        AtomicReference<AudioOfflineCache.FailureReason> failure = new AtomicReference<>();
        AudioOfflineCache.DownloadRequest rejected = AudioOfflineCache.startDownload(context, item(SECOND),
                (AudioOfflineCache.DetailedCallback) (ok, reason, message) -> failure.set(reason));
        assertNull(rejected);
        assertEquals(AudioOfflineCache.FailureReason.BUSY, failure.get());
        assertSame(existing, AudioOfflineCache.progress());
        assertTrue(AudioOfflineCache.isDownloading(FIRST));
        first.cancel();
    }

    @Test public void apiRateLimitIsReportedWithoutRetry() {
        AtomicInteger delivered = new AtomicInteger();
        AtomicReference<AudioOfflineCache.FailureReason> failure = new AtomicReference<>();
        AudioOfflineCache.DownloadRequest request = AudioOfflineCache.startDownload(context, item(FIRST),
                (AudioOfflineCache.DetailedCallback) (ok, reason, message) -> {
                    assertFalse(ok); failure.set(reason); delivered.incrementAndGet();
                });
        assertNotNull(request);
        repository.callback.onError(new VkAudioError(VkAudioError.Kind.RATE_LIMITED));
        shadowOf(Looper.getMainLooper()).idle();
        assertEquals(AudioOfflineCache.FailureReason.RATE_LIMITED, failure.get());
        assertEquals(1, delivered.get());
        assertEquals(1, repository.lookups.get());
    }

    @Test public void batchReservationProtectsStorageBetweenTracksWithoutBlockingPlayback() throws Exception {
        java.io.File dir = new java.io.File(new java.io.File(context.getNoBackupFilesDir(), "offline_audio"),
                Session.audioAccountHash(ACCOUNT));
        assertTrue(dir.mkdirs() || dir.isDirectory());
        String fileName = Session.audioAccountHash(FIRST);
        java.nio.file.Files.write(new java.io.File(dir, fileName + ".audio").toPath(), new byte[]{1, 2, 3});
        java.nio.file.Files.write(new java.io.File(dir, fileName + ".json").toPath(), "{}".getBytes(java.nio.charset.StandardCharsets.UTF_8));
        AudioOfflineCache.BatchReservation reservation = AudioOfflineCache.reserveBatch(context, Session.generation());
        assertNotNull(reservation);
        try {
            AudioOfflineCache.PlaybackLease lease = AudioOfflineCache.acquireFile(context, FIRST);
            assertNotNull("batch reservation must not block listening to saved audio", lease);
            lease.close();
            AtomicReference<AudioOfflineCache.ClearResult> clear = new AtomicReference<>(), remove = new AtomicReference<>();
            AudioOfflineCache.clearCurrent(context, Session.generation(), clear::set);
            AudioOfflineCache.remove(context, FIRST, Session.generation(), remove::set);
            shadowOf(Looper.getMainLooper()).idle();
            assertEquals(AudioOfflineCache.ClearResult.BUSY, clear.get());
            assertEquals(AudioOfflineCache.ClearResult.BUSY, remove.get());
            AtomicReference<AudioOfflineCache.FailureReason> other = new AtomicReference<>();
            assertNull(AudioOfflineCache.startDownload(context, item(SECOND),
                    (AudioOfflineCache.DetailedCallback) (ok, reason, message) -> other.set(reason)));
            assertEquals(AudioOfflineCache.FailureReason.BUSY, other.get());
            AudioOfflineCache.DownloadRequest own = AudioOfflineCache.startDownload(context, item(SECOND), (ok, msg) -> { }, reservation);
            assertNotNull(own);
            own.cancel();
        } finally { reservation.close(); }
    }

    @Test public void staleReservationCannotStartOrReleaseANewerBatch() {
        AudioOfflineCache.BatchReservation old = AudioOfflineCache.reserveBatch(context, Session.generation());
        assertNotNull(old);
        old.close();
        AudioOfflineCache.BatchReservation current = AudioOfflineCache.reserveBatch(context, Session.generation());
        assertNotNull(current);
        try {
            AtomicReference<AudioOfflineCache.FailureReason> failure = new AtomicReference<>();
            assertNull(AudioOfflineCache.startDownload(context, item(FIRST),
                    (AudioOfflineCache.DetailedCallback) (ok, reason, message) -> failure.set(reason), old));
            assertEquals(AudioOfflineCache.FailureReason.BUSY, failure.get());
            old.close();
            assertNull("closing old reservation must not release current reservation",
                    AudioOfflineCache.startDownload(context, item(FIRST), (ok, msg) -> { }));
            assertNotNull(AudioOfflineCache.startDownload(context, item(FIRST), (ok, msg) -> { }, current));
        } finally { AudioOfflineCache.cancelAll(); current.close(); }
    }

    @Test public void reservationFromPreviousSessionCannotStartDownload() {
        AudioOfflineCache.BatchReservation old = AudioOfflineCache.reserveBatch(context, Session.generation());
        assertNotNull(old);
        try {
            Session.save(context, "synthetic-new-token", ACCOUNT);
            AtomicReference<AudioOfflineCache.FailureReason> failure = new AtomicReference<>();
            assertNull(AudioOfflineCache.startDownload(context, item(FIRST),
                    (AudioOfflineCache.DetailedCallback) (ok, reason, message) -> failure.set(reason), old));
            assertEquals(AudioOfflineCache.FailureReason.AUTH, failure.get());
            assertEquals(0, repository.lookups.get());
        } finally { old.close(); }
    }

    @Test public void reservationDoesNotTakeOverAnExistingSingleDownload() {
        AudioOfflineCache.DownloadRequest single = AudioOfflineCache.startDownload(context, item(FIRST), (ok, msg) -> { });
        assertNotNull(single);
        try {
            assertNull(AudioOfflineCache.reserveBatch(context, Session.generation()));
            assertTrue(AudioOfflineCache.isDownloading(FIRST));
            assertEquals(0, repository.cancels.get());
        } finally { single.cancel(); }
    }

    @Test public void storageNetworkAndIndividualCdnFailuresRemainDistinct() {
        java.io.IOException outOfSpace = new java.io.IOException("write failed: ENOSPC");
        assertEquals(AudioOfflineCache.FailureReason.STORAGE_FULL,
                AudioOfflineCache.classifyTransferFailure(outOfSpace, outOfSpace.getMessage()));
        java.net.UnknownHostException disconnected = new java.net.UnknownHostException("synthetic.invalid");
        assertEquals(AudioOfflineCache.FailureReason.NETWORK,
                AudioOfflineCache.classifyTransferFailure(disconnected, disconnected.getMessage()));
        java.io.IOException refusedTrack = new java.io.IOException("http 403 synthetic.invalid");
        assertEquals(AudioOfflineCache.FailureReason.UNAVAILABLE,
                AudioOfflineCache.classifyTransferFailure(refusedTrack, refusedTrack.getMessage()));
    }

    @Test public void factoryFailureReleasesJobWithoutLeakingErrorOrBlockingNext() {
        AtomicInteger attempts = new AtomicInteger();
        AudioOfflineCache.setRepositoryFactoryForTests(ignored -> {
            if (attempts.getAndIncrement() == 0) throw new IllegalStateException("synthetic-secret");
            return repository;
        });
        AtomicReference<String> firstMessage = new AtomicReference<>();
        AudioOfflineCache.DownloadRequest first = AudioOfflineCache.startDownload(context, item(FIRST),
                (ok, message) -> firstMessage.set(message));
        assertNotNull(first);
        assertFalse(AudioOfflineCache.isDownloading(FIRST));
        AudioOfflineCache.DownloadRequest second = AudioOfflineCache.startDownload(context, item(SECOND), (ok, message) -> { });
        assertNotNull(second);
        first.cancel();
        assertTrue(AudioOfflineCache.isDownloading(SECOND));
        shadowOf(Looper.getMainLooper()).idle();
        assertNotNull(firstMessage.get());
        assertFalse(firstMessage.get().contains("synthetic-secret"));
        assertEquals(1, repository.lookups.get());
        second.cancel();
    }

    @Test public void synchronousLookupFailureReleasesJobAndReportsOnce() {
        AtomicInteger delivered = new AtomicInteger();
        repository.throwOnLookup = true;
        AudioOfflineCache.DownloadRequest first = AudioOfflineCache.startDownload(context, item(FIRST),
                (ok, message) -> { assertFalse(ok); delivered.incrementAndGet(); });
        assertNotNull(first);
        assertFalse(AudioOfflineCache.isDownloading(FIRST));
        repository.throwOnLookup = false;
        AudioOfflineCache.DownloadRequest second = AudioOfflineCache.startDownload(context, item(SECOND), (ok, message) -> { });
        assertNotNull(second);
        shadowOf(Looper.getMainLooper()).idle();
        assertEquals(1, delivered.get());
        assertTrue(AudioOfflineCache.isDownloading(SECOND));
        second.cancel();
    }

    private Object syntheticTransfer(AudioOfflineCache.Callback callback) throws Exception {
        Class<?> type = Class.forName("com.vktea.audio.AudioOfflineCache$Job");
        Constructor<?> constructor = type.getDeclaredConstructor(android.app.Application.class, MediaItem.class,
                String.class, String.class, long.class, AudioOfflineCache.Callback.class);
        constructor.setAccessible(true);
        Object job = constructor.newInstance(context.getApplicationContext(), item(FIRST), ACCOUNT,
                "synthetic-token", Session.generation(), callback);
        Field active = type.getDeclaredField("transferActive"); active.setAccessible(true); active.setBoolean(job, true);
        ReflectionHelpers.setStaticField(AudioOfflineCache.class, "job", job);
        ReflectionHelpers.setStaticField(AudioOfflineCache.class, "transfers", 1);
        return job;
    }
    private static void invokeFinish(Object job, boolean success, String message) throws Exception {
        Method method = AudioOfflineCache.class.getDeclaredMethod("finish", job.getClass(), boolean.class, String.class);
        method.setAccessible(true); method.invoke(null, job, success, message);
    }
    private static void invokeRelease(Object job) throws Exception {
        Method method = AudioOfflineCache.class.getDeclaredMethod("releaseTransfer", job.getClass());
        method.setAccessible(true); method.invoke(null, job);
    }
    private static void resetSyntheticTransfer() {
        ReflectionHelpers.setStaticField(AudioOfflineCache.class, "transfers", 0);
    }
    private static MediaItem item(String id) { return new MediaItem.Builder().setMediaId(id).build(); }

    private static final class FakeRepository implements VkAudioRepository {
        final AtomicInteger lookups = new AtomicInteger(), cancels = new AtomicInteger();
        Callback<List<VkAudioTrack>> callback;
        boolean throwOnLookup;
        @Override public Request getById(List<String> ids, Callback<List<VkAudioTrack>> callback) {
            lookups.incrementAndGet(); this.callback = callback;
            if (throwOnLookup) throw new IllegalStateException("synthetic-secret");
            return new Request() {
                boolean cancelled;
                @Override public void cancel() { if (!cancelled) { cancelled = true; cancels.incrementAndGet(); } }
                @Override public boolean isCanceled() { return cancelled; }
            };
        }
        @Override public Request getMyAudio(int offset, int count, Callback<VkAudioPage> callback) { throw new AssertionError(); }
        @Override public void close() { }
    }
}
