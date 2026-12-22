package com.vktea.audio;

import static org.junit.Assert.*;
import static org.robolectric.Shadows.shadowOf;

import android.content.Context;
import android.net.Uri;
import android.os.Looper;
import androidx.media3.common.MediaItem;
import androidx.media3.common.Player;
import androidx.media3.common.PlaybackException;
import androidx.media3.common.util.UnstableApi;
import androidx.media3.datasource.DefaultHttpDataSource;
import androidx.media3.datasource.ResolvingDataSource;
import androidx.media3.exoplayer.ExoPlayer;
import androidx.media3.exoplayer.analytics.AnalyticsListener;
import androidx.media3.exoplayer.source.LoadEventInfo;
import androidx.media3.exoplayer.source.MediaLoadData;
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory;

import com.vktea.audio.catalog.VkAudioPage;
import com.vktea.audio.catalog.VkAudioRepository;
import com.vktea.audio.catalog.VkAudioTrack;
import com.vktea.auth.Session;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.annotation.Config;
import org.robolectric.annotation.LooperMode;
import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.net.ServerSocket;
import java.net.Socket;
import java.net.InetAddress;
import java.io.BufferedReader;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.Collections;
import java.util.List;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

/** Media3 HLS network path with a loopback-only server; never talks to VK. */
@UnstableApi
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 28)
@LooperMode(LooperMode.Mode.PAUSED)
public class AudioHlsHttpRecoveryIntegrationTest {
    private static final String ID = "vk-audio:41_9";

    @Test public void actualHlsSegment403RefreshesUrlAndRepeatsRange() throws Exception {
        try (Fixture f = new Fixture()) {
            f.start();
            awaitGate(f);
            assertTrue(f.server.oldRanges.get() > 0);
            assertEquals(1, f.repo.count.get());
            f.gate.run();
            await(() -> f.completedSegment.get() == 3);
            await(() -> f.player.getPlaybackState() == Player.STATE_READY
                    || f.player.getPlaybackState() == Player.STATE_ENDED);
            assertEquals(2, f.repo.count.get());
            assertEquals(ID, f.player.getCurrentMediaItem().mediaId);
            assertEquals(1, f.player.getMediaItemCount());
            assertTrue(f.player.getPlayWhenReady());
            assertEquals(0, f.server.badRanges.get());
        }
    }

    @Test public void pauseCancelsPendingAfterRealHls403() throws Exception {
        try (Fixture f = new Fixture()) {
            f.start();
            awaitGate(f);
            f.player.pause();
            await(() -> f.gate.pending == null);
            assertEquals(1, f.repo.count.get());
            assertEquals(0, f.server.freshRanges.get());
        }
    }

    @Test public void sessionChangesBeforeRecoveryBlocksFreshRequest() throws Exception {
        try (Fixture f = new Fixture()) {
            f.start();
            await(() -> f.gate.pending != null);
            Session.save(f.context, "synthetic-session-b", "41");
            f.gate.run();
            assertEquals(1, f.repo.count.get());
            assertEquals(0, f.server.freshRequests.get());
        }
    }

    @Test public void sessionChangesAfterQueuedPrepareBlockFreshRequest() throws Exception {
        try (Fixture f = new Fixture()) {
            f.start();
            awaitGate(f);
            synchronized (Session.class) {
                f.gate.run();
                Session.save(f.context, "synthetic-session-b", "41");
            }
            await(() -> f.player.getPlayerError() != null && f.player.getPlaybackState() == Player.STATE_IDLE
                    && f.player.getPlayerError().errorCode != PlaybackException.ERROR_CODE_IO_BAD_HTTP_STATUS);
            assertEquals(1, f.repo.count.get());
            assertEquals(0, f.server.freshRanges.get());
        }
    }

    @Test public void stopCancelsInFlightResolutionAndDiscardsLateCallback() throws Exception {
        try (Fixture f = new Fixture()) {
            f.repo.holdFresh = true;
            f.start(); awaitGate(f); f.gate.run();
            await(() -> f.repo.pending != null);
            f.player.stop();
            await(() -> f.repo.heldRequest.canceled);
            f.repo.deliverLate();
            for (int i = 0; i < 20; i++) { shadowOf(Looper.getMainLooper()).idleFor(100, TimeUnit.MILLISECONDS); Thread.sleep(5); }
            assertEquals(0, f.server.freshRequests.get());
        }
    }

    @Test public void sessionChangesDuringResolutionDiscardLateCallback() throws Exception {
        try (Fixture f = new Fixture()) {
            f.repo.holdFresh = true;
            f.start(); awaitGate(f); f.gate.run();
            await(() -> f.repo.pending != null);
            Session.save(f.context, "synthetic-session-b", "41");
            f.repo.deliverLate();
            await(() -> f.player.getPlayerError() != null && f.player.getPlaybackState() == Player.STATE_IDLE
                    && f.player.getPlayerError().errorCode != PlaybackException.ERROR_CODE_IO_BAD_HTTP_STATUS);
            assertEquals(0, f.server.freshRequests.get());
        }
    }

    private static void awaitGate(Fixture f) throws Exception {
        try { await(() -> f.gate.pending != null); }
        catch (AssertionError timeout) {
            PlaybackException error = f.player.getPlayerError();
            java.io.StringWriter details = new java.io.StringWriter();
            if (error != null) error.printStackTrace(new java.io.PrintWriter(details));
            String causeType = details.toString();
            throw new AssertionError("HLS timeout: resolve=" + f.repo.count.get()
                    + ", oldRequests=" + f.server.oldRequests.get() + ", oldRanges=" + f.server.oldRanges.get()
                    + ", freshRequests=" + f.server.freshRequests.get() + ", badRanges=" + f.server.badRanges.get()
                    + ", state=" + f.player.getPlaybackState() + ", errorCode=" + (error == null ? "none" : error.errorCode)
                    + ", cause=" + causeType, timeout);
        }
    }

    interface Check { boolean get(); }
    private static void await(Check c) throws Exception {
        long end = System.nanoTime() + TimeUnit.SECONDS.toNanos(15);
        while (!c.get() && System.nanoTime() < end) {
            shadowOf(Looper.getMainLooper()).idleFor(100, TimeUnit.MILLISECONDS);
            Thread.sleep(5);
        }
        shadowOf(Looper.getMainLooper()).idle();
        assertTrue("Timed out waiting for real HLS pipeline", c.get());
    }

    private static final class Gate {
        volatile Runnable pending;
        void post(Runnable r) { pending = r; }
        void cancel(Runnable r) { if (pending == r) pending = null; }
        void run() { Runnable r = pending; pending = null; assertNotNull(r); r.run(); }
    }
    private static final class Fixture implements AutoCloseable {
        final Context context = RuntimeEnvironment.getApplication();
        final Server server;
        final Repository repo = new Repository();
        final Gate gate = new Gate();
        final AtomicInteger completedSegment = new AtomicInteger();
        final ExoPlayer player;
        final AudioHttpRecovery recovery;
        Fixture() throws Exception {
            Session.save(context, "synthetic-session-a", "41");
            server = new Server();
            AudioSourceErrorTracker tracker = new AudioSourceErrorTracker();
            ResolvingDataSource.Factory network = new ResolvingDataSource.Factory(
                    new DefaultHttpDataSource.Factory(), spec -> {
                        if ("https".equals(spec.uri.getScheme()) && "fixture.invalid".equals(spec.uri.getHost())
                                && spec.uri.getPort() == -1) {
                            Uri local = spec.uri.buildUpon().scheme("http").encodedAuthority("127.0.0.1:" + server.port()).build();
                            return spec.withUri(local);
                        }
                        // Media3 resolves segment URIs relative to the final manifest URI.
                        if ("http".equals(spec.uri.getScheme()) && "127.0.0.1".equals(spec.uri.getHost())
                                && spec.uri.getPort() == server.port()) return spec;
                        throw new java.io.IOException("Unexpected host");
                    });
            DefaultMediaSourceFactory children = new DefaultMediaSourceFactory(network);
            player = new ExoPlayer.Builder(context).setLooper(Looper.getMainLooper())
                    .setMediaSourceFactory(new VkAudioMediaSourceFactory(children, repo, () -> true,
                            null, VkAudioIds::apiId, tracker)).build();
            player.addAnalyticsListener(new AnalyticsListener() {
                @Override public void onLoadCompleted(EventTime time, LoadEventInfo info, MediaLoadData data) {
                    if (("/fresh.aac".equals(info.uri.getPath()) || "/fresh2.aac".equals(info.uri.getPath()))
                            && info.bytesLoaded == server.aac.length
                            && info.dataSpec.position == 128 && info.dataSpec.length == server.aac.length) {
                        int bit = "/fresh.aac".equals(info.uri.getPath()) ? 1 : 2;
                        completedSegment.getAndUpdate(value -> value | bit);
                    }
                }
            });
            recovery = new AudioHttpRecovery(player, gate::post, gate::cancel, tracker, () -> true, Session::generation);
        }
        void start() { player.setMediaItem(new MediaItem.Builder().setMediaId(ID).build()); player.setPlayWhenReady(true); player.prepare(); }
        @Override public void close() {
            recovery.close(); player.release(); repo.close(); server.close();
            context.getSharedPreferences("session", Context.MODE_PRIVATE).edit().clear().commit();
        }
    }
    private static final class Repository implements VkAudioRepository {
        final AtomicInteger count = new AtomicInteger();
        volatile boolean holdFresh;
        volatile Callback<List<VkAudioTrack>> pending;
        volatile FakeRequest heldRequest;
        @Override public Request getMyAudio(int o, int c, Callback<VkAudioPage> cb) { throw new AssertionError(); }
        @Override public Request getById(List<String> ids, Callback<List<VkAudioTrack>> cb) {
            int n = count.incrementAndGet();
            FakeRequest request = new FakeRequest();
            if (n > 1 && holdFresh) { heldRequest = request; pending = cb; }
            else cb.onSuccess(track(n == 1 ? "old" : "fresh"));
            return request;
        }
        void deliverLate() { Callback<List<VkAudioTrack>> cb = pending; assertNotNull(cb); cb.onSuccess(track("fresh")); }
        static List<VkAudioTrack> track(String version) { return Collections.singletonList(new VkAudioTrack(9, 41, "", "", 1,
                "https://fixture.invalid/" + version + ".m3u8", "", true)); }
        public void close() {}
    }
    private static final class FakeRequest implements VkAudioRepository.Request {
        volatile boolean canceled;
        public void cancel() { canceled = true; }
        public boolean isCanceled() { return canceled; }
    }
    private static final class Server implements AutoCloseable {
        final ServerSocket server;
        final Thread thread;
        final byte[] aac;
        final AtomicInteger oldRanges = new AtomicInteger(), freshRanges = new AtomicInteger(), badRanges = new AtomicInteger(), freshRequests = new AtomicInteger(), oldRequests = new AtomicInteger();
        Server() throws Exception {
            try (InputStream in = AudioHlsHttpRecoveryIntegrationTest.class.getResourceAsStream("/audio-hls/sine.aac")) {
                assertNotNull(in); ByteArrayOutputStream out = new ByteArrayOutputStream(); byte[] b = new byte[4096]; int n;
                while ((n = in.read(b)) != -1) out.write(b, 0, n); aac = out.toByteArray();
            }
            server = new ServerSocket(0, 10, InetAddress.getByName("127.0.0.1"));
            thread = new Thread(() -> {
                while (!server.isClosed()) {
                    try (Socket client = server.accept()) { handle(client); }
                    catch (IOException ignored) { if (server.isClosed()) return; }
                }
            }, "synthetic-hls-server");
            thread.setDaemon(true); thread.start();
        }
        private void handle(Socket client) throws IOException {
            client.setSoTimeout(5000);
            BufferedReader reader = new BufferedReader(new InputStreamReader(client.getInputStream(), StandardCharsets.US_ASCII));
            String request = reader.readLine(); if (request == null) return;
            String[] parts = request.split(" "); if (parts.length < 2) return;
            String path = parts[1], range = null, line;
            while ((line = reader.readLine()) != null && !line.isEmpty()) {
                int colon = line.indexOf(':');
                if (colon > 0 && line.substring(0, colon).equalsIgnoreCase("Range")) range = line.substring(colon + 1).trim();
            }
            boolean old = path.startsWith("/old");
            if (path.startsWith("/fresh")) freshRequests.incrementAndGet();
            if (old) oldRequests.incrementAndGet();
            byte[] data = new byte[0]; String status = "404 Not Found", extra = "";
            if (path.endsWith(".m3u8")) {
                String prefix = old ? "old" : "fresh";
                String body = "#EXTM3U\n#EXT-X-VERSION:4\n#EXT-X-TARGETDURATION:1\n"
                        + "#EXTINF:1,\n#EXT-X-BYTERANGE:" + aac.length + "@128\n" + prefix + ".aac\n"
                        + "#EXTINF:1,\n#EXT-X-BYTERANGE:" + aac.length + "@128\n" + prefix + "2.aac\n#EXT-X-ENDLIST\n";
                data = body.getBytes(StandardCharsets.UTF_8); status = "200 OK";
            } else if (path.endsWith(".aac")) {
                if (!("bytes=128-" + (127 + aac.length)).equals(range)) badRanges.incrementAndGet();
                if (old) { oldRanges.incrementAndGet(); status = "403 Forbidden"; }
                else { freshRanges.incrementAndGet(); status = "206 Partial Content"; data = aac; extra = "Content-Range: bytes 128-" + (127 + aac.length) + "/" + (128 + aac.length) + "\r\n"; }
            }
            OutputStream out = client.getOutputStream();
            out.write(("HTTP/1.1 " + status + "\r\nContent-Length: " + data.length + "\r\nConnection: close\r\n" + extra + "\r\n").getBytes(StandardCharsets.US_ASCII));
            out.write(data); out.flush();
        }
        int port() { return server.getLocalPort(); }
        public void close() { try { server.close(); thread.join(2000); } catch (Exception ignored) { Thread.currentThread().interrupt(); } }
    }
}
