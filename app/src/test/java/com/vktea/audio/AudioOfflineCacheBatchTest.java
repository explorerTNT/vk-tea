package com.vktea.audio;

import static org.junit.Assert.*;
import static org.robolectric.Shadows.shadowOf;

import android.content.Context;
import android.os.Handler;
import android.os.Looper;
import androidx.media3.common.MediaItem;
import com.vktea.auth.Session;
import com.vktea.audio.catalog.VkAudioPage;
import com.vktea.audio.catalog.VkAudioRepository;
import com.vktea.audio.catalog.VkAudioTrack;
import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import okhttp3.MediaType;
import okhttp3.OkHttpClient;
import okhttp3.Protocol;
import okhttp3.Response;
import okhttp3.ResponseBody;
import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.annotation.Config;
import org.robolectric.annotation.LooperMode;

/** Batch starts are checked against the real cache lock, using synthetic data only. */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 28)
@LooperMode(LooperMode.Mode.PAUSED)
public class AudioOfflineCacheBatchTest {
    private Context context;
    private final List<FakeRepository> repositories = new ArrayList<>();
    private final AtomicInteger httpRequests = new AtomicInteger();
    private boolean resolve;

    @Before public void setup() {
        context = RuntimeEnvironment.getApplication();
        context.getSharedPreferences("session", Context.MODE_PRIVATE).edit().clear().commit();
        Session.save(context, "synthetic-token", "94021");
        OkHttpClient client = new OkHttpClient.Builder().addInterceptor(chain -> {
            httpRequests.incrementAndGet();
            return new Response.Builder().request(chain.request()).protocol(Protocol.HTTP_1_1)
                    .code(200).message("Synthetic")
                    .body(ResponseBody.create("ID3-synthetic-batch-audio".getBytes(StandardCharsets.UTF_8),
                            MediaType.parse("audio/mpeg"))).build();
        }).build();
        AudioOfflineCache.setTransportForTests(ignored -> {
            FakeRepository repository = new FakeRepository(resolve);
            repositories.add(repository);
            return repository;
        }, client);
        // The native Android directory cleaner is not available in Windows Robolectric.
        AudioOfflineCache.setChildCleanerForTests(file -> !file.exists() || file.delete());
    }

    @After public void cleanup() {
        AudioOfflineCache.cancelAll();
        shadowOf(Looper.getMainLooper()).idle();
        AudioOfflineCache.setTransportForTests(null, null);
        AudioOfflineCache.setChildCleanerForTests(null);
        AudioOfflineCache.setFreeSpaceForTests(null);
        context.getSharedPreferences("session", Context.MODE_PRIVATE).edit().clear().commit();
    }

    @Test public void busyStartDoesNotStartAnotherRequestOrCancelTheExistingOne() {
        AtomicInteger rejectedCallbacks = new AtomicInteger();
        AudioOfflineCache.BatchStart first = AudioOfflineCache.startForBatch(context, item(1), Session.generation(), (ok, error) -> {});
        assertEquals(AudioOfflineCache.BatchStartStatus.STARTED, first.status);
        assertNotNull(first.request);
        assertEquals(1, repositories.size());

        AudioOfflineCache.BatchStart busy = AudioOfflineCache.startForBatch(context, item(2), Session.generation(),
                (ok, error) -> rejectedCallbacks.incrementAndGet());
        assertEquals(AudioOfflineCache.BatchStartStatus.BUSY, busy.status);
        assertNull(busy.request);
        assertEquals(1, repositories.size());
        assertFalse(repositories.get(0).request.isCanceled());
        assertTrue(AudioOfflineCache.isDownloading(item(1).mediaId));
        shadowOf(Looper.getMainLooper()).idle();
        assertEquals(0, rejectedCallbacks.get());
        assertEquals(0, httpRequests.get());
    }

    @Test public void staleSessionGenerationCannotStartAJob() {
        AtomicInteger callbacks = new AtomicInteger();
        AudioOfflineCache.BatchStart stale = AudioOfflineCache.startForBatch(context, item(9),
                Session.generation() - 1, (ok, error) -> callbacks.incrementAndGet());
        assertEquals(AudioOfflineCache.BatchStartStatus.INVALID, stale.status);
        assertNull(stale.request);
        assertTrue(repositories.isEmpty());
        assertFalse(AudioOfflineCache.isDownloading(item(9).mediaId));
        shadowOf(Looper.getMainLooper()).idle();
        assertEquals(0, callbacks.get());
    }

    @Test public void staleHandleCannotCancelLaterJobEvenForSameTrack() {
        AudioOfflineCache.BatchStart first = AudioOfflineCache.startForBatch(context, item(3), Session.generation(), (ok, error) -> {});
        assertEquals(AudioOfflineCache.BatchStartStatus.STARTED, first.status);
        assertNotNull(first.request);
        first.request.cancel();
        assertTrue(repositories.get(0).request.isCanceled());

        AudioOfflineCache.BatchStart next = AudioOfflineCache.startForBatch(context, item(3), Session.generation(), (ok, error) -> {});
        assertEquals(AudioOfflineCache.BatchStartStatus.STARTED, next.status);
        assertNotNull(next.request);
        assertEquals(2, repositories.size());
        first.request.cancel();
        assertFalse(repositories.get(1).request.isCanceled());
        assertTrue(AudioOfflineCache.isDownloading(item(3).mediaId));
        next.request.cancel();
        assertTrue(repositories.get(1).request.isCanceled());
    }

    @Test public void existingCompleteFileIsSkippedWithoutReplacementOrNetwork() throws Exception {
        resolve = true;
        AtomicReference<Boolean> completed = new AtomicReference<>();
        AudioOfflineCache.BatchStart initial = AudioOfflineCache.startForBatch(context, item(4), Session.generation(),
                (ok, error) -> completed.set(ok));
        assertEquals(AudioOfflineCache.BatchStartStatus.STARTED, initial.status);
        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(10);
        while (completed.get() == null && System.nanoTime() < deadline) {
            shadowOf(Looper.getMainLooper()).idle();
            Thread.sleep(5);
        }
        assertEquals(Boolean.TRUE, completed.get());
        File saved = AudioOfflineCache.findFile(context, item(4).mediaId);
        assertNotNull(saved);
        byte[] before = Files.readAllBytes(saved.toPath());
        assertEquals(1, httpRequests.get());

        AtomicInteger skippedCallbacks = new AtomicInteger();
        AudioOfflineCache.BatchStart skipped = AudioOfflineCache.startForBatch(context, item(4), Session.generation(),
                (ok, error) -> skippedCallbacks.incrementAndGet());
        assertEquals(AudioOfflineCache.BatchStartStatus.ALREADY_SAVED, skipped.status);
        assertNull(skipped.request);
        shadowOf(Looper.getMainLooper()).idle();
        assertEquals(0, skippedCallbacks.get());
        assertEquals(1, repositories.size());
        assertEquals(1, httpRequests.get());
        assertArrayEquals(before, Files.readAllBytes(saved.toPath()));
    }

    @Test public void lackOfFreeSpaceBeforeTransferDoesNotRequestAudioOrDamageSavedTrack() throws Exception {
        resolve = true;
        File saved = saveInitialTrack(5);
        byte[] before = Files.readAllBytes(saved.toPath());
        AudioOfflineCache.setFreeSpaceForTests(dir -> AudioOfflineCache.MIN_FREE_BYTES - 1);
        AtomicReference<Boolean> result = new AtomicReference<>();
        AtomicReference<String> message = new AtomicReference<>();
        AudioOfflineCache.BatchStart start = AudioOfflineCache.startForBatch(context, item(6), Session.generation(),
                (ok, error) -> { result.set(ok); message.set(error); });
        assertEquals(AudioOfflineCache.BatchStartStatus.STARTED, start.status);
        await(result);
        assertEquals(Boolean.FALSE, result.get());
        assertEquals(context.getString(com.vktea.R.string.audio_offline_no_space), message.get());
        assertEquals(1, httpRequests.get()); // only the previous successful track
        assertFalse(AudioOfflineCache.isSaved(context, item(6).mediaId));
        assertArrayEquals(before, Files.readAllBytes(saved.toPath()));
    }

    @Test public void spaceExhaustedDuringWriteDiscardsPartialAndKeepsSavedTrack() throws Exception {
        resolve = true;
        File saved = saveInitialTrack(7);
        byte[] before = Files.readAllBytes(saved.toPath());
        AtomicInteger checks = new AtomicInteger();
        AudioOfflineCache.setFreeSpaceForTests(dir -> checks.incrementAndGet() <= 3
                ? AudioOfflineCache.MIN_FREE_BYTES + 1024 : 0);
        AtomicReference<Boolean> result = new AtomicReference<>();
        AtomicReference<String> message = new AtomicReference<>();
        AudioOfflineCache.BatchStart start = AudioOfflineCache.startForBatch(context, item(8), Session.generation(),
                (ok, error) -> { result.set(ok); message.set(error); });
        assertEquals(AudioOfflineCache.BatchStartStatus.STARTED, start.status);
        await(result);
        assertEquals(Boolean.FALSE, result.get());
        assertEquals(context.getString(com.vktea.R.string.audio_offline_no_space), message.get());
        assertTrue("space must be checked again while copying", checks.get() >= 4);
        assertFalse(AudioOfflineCache.isSaved(context, item(8).mediaId));
        assertArrayEquals(before, Files.readAllBytes(saved.toPath()));
    }

    private File saveInitialTrack(int id) throws Exception {
        AtomicReference<Boolean> result = new AtomicReference<>();
        AudioOfflineCache.BatchStart start = AudioOfflineCache.startForBatch(context, item(id), Session.generation(),
                (ok, error) -> result.set(ok));
        assertEquals(AudioOfflineCache.BatchStartStatus.STARTED, start.status);
        await(result);
        assertEquals(Boolean.TRUE, result.get());
        File saved = AudioOfflineCache.findFile(context, item(id).mediaId);
        assertNotNull(saved);
        return saved;
    }

    private static void await(AtomicReference<Boolean> result) throws Exception {
        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(10);
        while (result.get() == null && System.nanoTime() < deadline) {
            shadowOf(Looper.getMainLooper()).idle();
            Thread.sleep(5);
        }
        assertNotNull("download did not complete", result.get());
    }

    private static MediaItem item(int id) {
        return new MediaItem.Builder().setMediaId("vk-audio:94021_" + id).build();
    }

    private static final class FakeRepository implements VkAudioRepository {
        final FakeRequest request = new FakeRequest();
        final boolean resolve;
        FakeRepository(boolean resolve) { this.resolve = resolve; }
        @Override public Request getMyAudio(int offset, int count, Callback<VkAudioPage> callback) {
            throw new UnsupportedOperationException();
        }
        @Override public Request getById(List<String> ids, Callback<List<VkAudioTrack>> callback) {
            if (resolve) {
                int id = Integer.parseInt(ids.get(0).split("_")[1]);
                VkAudioTrack track = new VkAudioTrack(id, 94021, "Synthetic", "Track", 4,
                        "https://example.invalid/audio.mp3", "", true);
                new Handler(Looper.getMainLooper()).post(() -> {
                    if (!request.isCanceled()) callback.onSuccess(Collections.singletonList(track));
                });
            }
            return request;
        }
        @Override public void close() { }
    }

    private static final class FakeRequest implements VkAudioRepository.Request {
        private boolean cancelled;
        @Override public void cancel() { cancelled = true; }
        @Override public boolean isCanceled() { return cancelled; }
    }
}
