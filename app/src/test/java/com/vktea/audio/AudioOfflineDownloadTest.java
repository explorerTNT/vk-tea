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
import java.io.IOException;
import java.net.SocketTimeoutException;
import java.nio.charset.StandardCharsets;
import java.util.Collections;
import java.util.List;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import okhttp3.MediaType;
import okhttp3.OkHttpClient;
import okhttp3.Protocol;
import okhttp3.Request;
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

@RunWith(RobolectricTestRunner.class)
@Config(sdk = 28)
@LooperMode(LooperMode.Mode.PAUSED)
public class AudioOfflineDownloadTest {
    private Context context;
    private final AtomicInteger requests = new AtomicInteger();
    private final AtomicInteger completed = new AtomicInteger();
    private final AtomicReference<String> failure = new AtomicReference<>();
    private OkHttpClient fakeClient;

    @Before public void setup() {
        context = RuntimeEnvironment.getApplication();
        context.getSharedPreferences("session", Context.MODE_PRIVATE).edit().clear().commit();
        Session.save(context, "synthetic-token", "41");
        fakeClient = new OkHttpClient.Builder().addInterceptor(chain -> {
            requests.incrementAndGet();
            String path = chain.request().url().encodedPath();
            String content = path.endsWith(".m3u8")
                    ? "#EXTM3U\n#EXT-X-TARGETDURATION:4\n#EXTINF:4,\nsegment.aac\n#EXT-X-ENDLIST\n"
                    : "ID3-synthetic-audio-data";
            return new Response.Builder().request(chain.request()).protocol(Protocol.HTTP_1_1)
                    .code(200).message("Synthetic")
                    .body(ResponseBody.create(content.getBytes(StandardCharsets.UTF_8),
                            MediaType.parse(path.endsWith(".m3u8") ? "application/vnd.apple.mpegurl" : "audio/mpeg")))
                    .build();
        }).build();
        AudioOfflineCache.setTransportForTests(ignored -> new FakeRepository(), fakeClient);
        // Robolectric on Windows cannot provide Android's descriptor-relative cleaner.
        AudioOfflineCache.setChildCleanerForTests(file -> !file.exists() || file.delete());
    }

    @After public void cleanup() {
        AudioOfflineCache.cancelAll();
        AudioOfflineCache.setTransportForTests(null, null);
        AudioOfflineCache.setChildCleanerForTests(null);
        context.getSharedPreferences("session", Context.MODE_PRIVATE).edit().clear().commit();
    }

    @Test public void immediatelyStartingNextDownloadFromSuccessCallbackDoesNotSeeBusy() throws Exception {
        downloadNext(1);
        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(10);
        while (completed.get() < 3 && failure.get() == null && System.nanoTime() < deadline) {
            shadowOf(Looper.getMainLooper()).idle();
            Thread.sleep(5);
        }
        shadowOf(Looper.getMainLooper()).idle();
        assertNull(failure.get());
        assertEquals(3, completed.get());
        assertEquals(4, requests.get()); // MP3, HLS playlist + segment, MP3.
        assertTrue(AudioOfflineCache.isSaved(context, "vk-audio:41_1"));
        assertTrue(AudioOfflineCache.isSaved(context, "vk-audio:41_2"));
        assertTrue(AudioOfflineCache.isSaved(context, "vk-audio:41_3"));
    }

    @Test public void completionWaitsForTemporaryHlsCleanupBeforeStartingNextDownload() throws Exception {
        CountDownLatch cleaning = new CountDownLatch(1);
        CountDownLatch release = new CountDownLatch(1);
        AudioOfflineCache.setChildCleanerForTests(file -> {
            if (file.getName().startsWith("hls-") && file.getName().endsWith(".part")) {
                cleaning.countDown();
                try { if (!release.await(5, TimeUnit.SECONDS)) return false; }
                catch (InterruptedException error) { Thread.currentThread().interrupt(); return false; }
            }
            return !file.exists() || file.delete();
        });
        try {
            downloadNext(2);
            long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(5);
            while (cleaning.getCount() != 0 && System.nanoTime() < deadline) {
                shadowOf(Looper.getMainLooper()).idle();
                Thread.sleep(5);
            }
            assertEquals("HLS cleanup was not reached", 0, cleaning.getCount());
            shadowOf(Looper.getMainLooper()).idle();
            assertEquals("Completion cannot precede cleanup", 0, completed.get());
            assertNull(failure.get());
            release.countDown();
            deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(10);
            while (completed.get() < 2 && failure.get() == null && System.nanoTime() < deadline) {
                shadowOf(Looper.getMainLooper()).idle();
                Thread.sleep(5);
            }
            assertNull(failure.get());
            assertEquals(2, completed.get());
        } finally { release.countDown(); }
    }

    private void downloadNext(int id) {
        MediaItem item = new MediaItem.Builder().setMediaId("vk-audio:41_" + id).build();
        AudioOfflineCache.download(context, item, (success, error) -> {
            if (!success) { failure.set(error); return; }
            completed.incrementAndGet();
            if (id < 3) downloadNext(id + 1);
        });
    }

    @Test public void repositoryCreationFailureReleasesJobWithoutExposingDetails() throws Exception {
        verifyRepositorySetupFailure(true);
    }

    @Test public void getByIdAndCloseFailureReleasesJobWithoutExposingDetails() throws Exception {
        verifyRepositorySetupFailure(false);
    }

    private void verifyRepositorySetupFailure(boolean creationFailure) throws Exception {
        AtomicInteger created = new AtomicInteger();
        AtomicInteger callbacks = new AtomicInteger();
        AtomicReference<String> message = new AtomicReference<>();
        AtomicReference<Boolean> next = new AtomicReference<>();
        AudioOfflineCache.setTransportForTests(ignored -> {
            if (created.incrementAndGet() != 1) return new FakeRepository();
            if (creationFailure) throw new IllegalStateException("synthetic-private-token");
            return new VkAudioRepository() {
                @Override public Request getMyAudio(int offset, int count, Callback<VkAudioPage> callback) {
                    throw new UnsupportedOperationException();
                }
                @Override public Request getById(List<String> ids, Callback<List<VkAudioTrack>> callback) {
                    throw new IllegalStateException("synthetic-private-url");
                }
                @Override public void close() { throw new IllegalStateException("synthetic-private-close"); }
            };
        }, fakeClient);
        AudioOfflineCache.download(context, new MediaItem.Builder().setMediaId("vk-audio:41_1").build(), (success, error) -> {
            callbacks.incrementAndGet();
            if (success) { message.set("unexpected success"); return; }
            message.set(error);
            AudioOfflineCache.download(context, new MediaItem.Builder().setMediaId("vk-audio:41_3").build(),
                    (nextSuccess, ignored) -> next.set(nextSuccess));
        });
        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(10);
        while ((message.get() == null || next.get() == null) && System.nanoTime() < deadline) {
            shadowOf(Looper.getMainLooper()).idle();
            Thread.sleep(5);
        }
        assertEquals(1, callbacks.get());
        assertNotNull(message.get());
        assertFalse(message.get().contains("synthetic-private"));
        assertEquals(2, created.get());
        assertEquals(Boolean.TRUE, next.get());
        assertTrue(AudioOfflineCache.isSaved(context, "vk-audio:41_3"));
    }

    @Test public void failuresRevealOnlySafeReasonAndHttpStatus() throws Exception {
        int[] statuses = {302, 401, 403, 404, 429, 503};
        for (int status : statuses) {
            Request request = new Request.Builder().url("https://example.invalid/private-token").build();
            Response response = new Response.Builder().request(request).protocol(Protocol.HTTP_1_1)
                    .code(status).message("private-body-and-token").body(ResponseBody.create(new byte[0], null)).build();
            try {
                AudioOfflineCache.validateResponse(response);
                fail("HTTP " + status + " accepted");
            } catch (AudioOfflineFailure error) {
                assertEquals(AudioOfflineFailure.Reason.HTTP, error.reason);
                assertEquals(status, error.status);
                String text = error.describe(context);
                assertTrue(text.contains(Integer.toString(status)));
                assertFalse(text.contains("private"));
                assertFalse(error.toString().contains("token"));
                assertNull(error.getCause());
            } finally { response.close(); }
        }
        assertEquals(AudioOfflineFailure.Reason.TIMEOUT,
                AudioOfflineFailure.network(new SocketTimeoutException("synthetic-private-url")).reason);
        assertEquals(AudioOfflineFailure.Reason.NETWORK,
                AudioOfflineFailure.network(new IOException("synthetic-private-url")).reason);
    }

    @Test public void hlsSegmentFailureIsReportedWithoutPrivateUrlAndNextTrackStillStarts() throws Exception {
        OkHttpClient fake = new OkHttpClient.Builder().addInterceptor(chain -> {
            String path = chain.request().url().encodedPath();
            int status = path.endsWith("segment.aac") ? 403 : 200;
            String content = path.endsWith(".m3u8")
                    ? "#EXTM3U\n#EXT-X-TARGETDURATION:4\n#EXTINF:4,\nsegment.aac\n#EXT-X-ENDLIST\n"
                    : "ID3-synthetic-audio-data";
            return new Response.Builder().request(chain.request()).protocol(Protocol.HTTP_1_1)
                    .code(status).message("synthetic-private-body")
                    .body(ResponseBody.create(content.getBytes(StandardCharsets.UTF_8),
                            MediaType.parse(path.endsWith(".m3u8") ? "application/vnd.apple.mpegurl" : "audio/mpeg")))
                    .build();
        }).build();
        AudioOfflineCache.setTransportForTests(ignored -> new FakeRepository(), fake);
        AtomicReference<String> message = new AtomicReference<>();
        AtomicReference<Boolean> next = new AtomicReference<>();
        AudioOfflineCache.download(context, new MediaItem.Builder().setMediaId("vk-audio:41_2").build(), (success, error) -> {
            if (success) { message.set("unexpected success"); return; }
            message.set(error);
            AudioOfflineCache.download(context, new MediaItem.Builder().setMediaId("vk-audio:41_1").build(),
                    (nextSuccess, ignored) -> next.set(nextSuccess));
        });
        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(10);
        while ((message.get() == null || next.get() == null) && System.nanoTime() < deadline) {
            shadowOf(Looper.getMainLooper()).idle();
            Thread.sleep(5);
        }
        assertNotNull(message.get());
        assertTrue(message.get().contains("HTTP 403"));
        assertFalse(message.get().contains("example.invalid"));
        assertFalse(message.get().contains("synthetic-private"));
        assertEquals(Boolean.TRUE, next.get());
        assertFalse(AudioOfflineCache.isSaved(context, "vk-audio:41_2"));
        assertTrue(AudioOfflineCache.isSaved(context, "vk-audio:41_1"));
    }

    @Test public void cancellationWaitsForWorkerAndDeliversOneResult() throws Exception {
        CountDownLatch entered = new CountDownLatch(1);
        CountDownLatch release = new CountDownLatch(1);
        OkHttpClient blocking = new OkHttpClient.Builder().addInterceptor(chain -> {
            entered.countDown();
            try { if (!release.await(5, TimeUnit.SECONDS)) throw new IOException("synthetic timeout"); }
            catch (InterruptedException error) { Thread.currentThread().interrupt(); throw new IOException("interrupted"); }
            if (chain.call().isCanceled()) throw new IOException("synthetic cancelled request");
            return new Response.Builder().request(chain.request()).protocol(Protocol.HTTP_1_1)
                    .code(200).message("Synthetic")
                    .body(ResponseBody.create("ID3-synthetic-audio-data", MediaType.parse("audio/mpeg"))).build();
        }).build();
        AudioOfflineCache.setTransportForTests(ignored -> new FakeRepository(), blocking);
        AtomicInteger callbacks = new AtomicInteger();
        AtomicReference<Boolean> result = new AtomicReference<>();
        try {
            AudioOfflineCache.download(context, new MediaItem.Builder().setMediaId("vk-audio:41_1").build(),
                    (success, message) -> { result.set(success); callbacks.incrementAndGet(); });
            long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(5);
            while (entered.getCount() != 0 && System.nanoTime() < deadline) {
                shadowOf(Looper.getMainLooper()).idle();
                Thread.sleep(5);
            }
            assertEquals(0, entered.getCount());
            AudioOfflineCache.cancel("vk-audio:41_1");
            shadowOf(Looper.getMainLooper()).idle();
            assertEquals(0, callbacks.get());
            release.countDown();
            deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(5);
            while (callbacks.get() == 0 && System.nanoTime() < deadline) {
                shadowOf(Looper.getMainLooper()).idle();
                Thread.sleep(5);
            }
            shadowOf(Looper.getMainLooper()).idle();
            assertEquals(1, callbacks.get());
            assertEquals(Boolean.FALSE, result.get());
            assertFalse(AudioOfflineCache.isSaved(context, "vk-audio:41_1"));
        } finally { release.countDown(); }
    }

    private static final class FakeRepository implements VkAudioRepository {
        @Override public Request getMyAudio(int offset, int count, Callback<VkAudioPage> callback) {
            throw new UnsupportedOperationException();
        }
        @Override public Request getById(List<String> ids, Callback<List<VkAudioTrack>> callback) {
            int id = Integer.parseInt(ids.get(0).split("_")[1]);
            String url = "https://example.invalid/" + id + (id == 2 ? ".m3u8" : ".mp3");
            VkAudioTrack track = new VkAudioTrack(id, 41, "Synthetic", "Track " + id, 4, url, "", true);
            new Handler(Looper.getMainLooper()).post(() -> callback.onSuccess(Collections.singletonList(track)));
            return new Request() {
                @Override public void cancel() { }
                @Override public boolean isCanceled() { return false; }
            };
        }
        @Override public void close() { }
    }
}
