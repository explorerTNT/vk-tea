package com.vktea.audio;

import android.graphics.BitmapFactory;
import android.os.Handler;
import android.os.Looper;
import androidx.annotation.Nullable;
import androidx.media3.common.MediaItem;
import com.vktea.auth.Session;
import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import okhttp3.Call;
import okhttp3.OkHttpClient;
import okhttp3.Request;
import okhttp3.Response;

/** Optional in-memory thumbnails for VK catalog pages. Never performs VK API calls. */
public final class AudioListArtwork {
    public interface Callback { void onArtwork(byte[] bytes); }
    private static final int MAX_BYTES = 2 * 1024 * 1024;
    private static final long MAX_CACHE_BYTES = 12L * 1024 * 1024;
    private static final int MAX_CACHE_ITEMS = 1000;
    private static final int MAX_PENDING = 1000;
    private static final int MAX_CALLBACKS = 100;
    private static final long RETRY_AFTER_MS = 30_000;
    private static final Object LOCK = new Object();
    private static final Handler MAIN = new Handler(Looper.getMainLooper());
    private static final ThreadPoolExecutor WORKERS = new ThreadPoolExecutor(3, 3, 30, TimeUnit.SECONDS,
            new ArrayBlockingQueue<>(MAX_PENDING), runnable -> {
                Thread thread = new Thread(runnable, "vk-tea-audio-thumbnails");
                thread.setDaemon(true);
                return thread;
            });
    private static final OkHttpClient DEFAULT_HTTP = new OkHttpClient.Builder()
            .followRedirects(false).followSslRedirects(false).retryOnConnectionFailure(false)
            .connectTimeout(10, TimeUnit.SECONDS).readTimeout(15, TimeUnit.SECONDS)
            .callTimeout(20, TimeUnit.SECONDS).build();
    private static volatile OkHttpClient http = DEFAULT_HTTP;
    private static final LinkedHashMap<String, byte[]> CACHE = new LinkedHashMap<>(16, .75f, true);
    private static final LinkedHashMap<String, Long> FAILURES = new LinkedHashMap<String, Long>(16, .75f, true) {
        @Override protected boolean removeEldestEntry(Map.Entry<String, Long> item) { return size() > MAX_CACHE_ITEMS; }
    };
    private static final Map<String, Work> ACTIVE = new LinkedHashMap<>();
    private static long cacheBytes;
    private static long generation = -1;

    private static final class Waiter {
        final String mediaId;
        final Callback callback;
        Waiter(String id, Callback callback) { this.mediaId = id; this.callback = callback; }
    }
    private static final class Work {
        final String url;
        final long session;
        final List<Waiter> waiters = new ArrayList<>();
        @Nullable volatile Call call;
        volatile boolean cancelled;
        Work(String url, long session) { this.url = url; this.session = session; }
    }
    private AudioListArtwork() { }

    /** Queue thumbnails for a received page, bounded independently of list size. */
    public static void prefetch(List<MediaItem> items) {
        if (items == null) return;
        for (MediaItem item : items) {
            if (item == null) continue;
            request(item.mediaId, null);
        }
    }

    /** Returns cached bytes or delivers them on main; never accepts a URL from MediaSession. */
    public static void request(String mediaId, @Nullable Callback callback) {
        if (mediaId == null) return;
        synchronized (Session.class) {
            long session = Session.generation();
            String url = AudioArtworkSources.get(mediaId);
            if (url == null || !AudioArtworkSources.safeUrl(url)) return;
            byte[] cached;
            synchronized (LOCK) {
                if (generation != session) clearLocked(session);
                cached = CACHE.get(url);
                if (cached == null) {
                    Long failed = FAILURES.get(url);
                    if (failed != null && android.os.SystemClock.elapsedRealtime() - failed < RETRY_AFTER_MS) return;
                    Work work = ACTIVE.get(url);
                    if (work == null) {
                        work = new Work(url, session);
                        ACTIVE.put(url, work);
                        Work submitted = work;
                        try { WORKERS.execute(() -> fetch(submitted)); }
                        catch (RuntimeException rejected) { ACTIVE.remove(url); return; }
                    }
                    if (callback != null && work.waiters.size() < MAX_CALLBACKS)
                        work.waiters.add(new Waiter(mediaId, callback));
                    return;
                }
            }
            if (callback != null) callback.onArtwork(cached);
        }
    }

    private static void fetch(Work work) {
        byte[] bytes = null;
        try {
            Call pending = http.newCall(new Request.Builder().url(work.url).get().build());
            synchronized (LOCK) {
                if (work.cancelled || generation != work.session) return;
                work.call = pending;
            }
            try (Response response = pending.execute()) {
                if (response.isSuccessful() && response.body() != null
                        && response.body().contentLength() <= MAX_BYTES) {
                    try (InputStream input = response.body().byteStream(); ByteArrayOutputStream output = new ByteArrayOutputStream()) {
                        byte[] buffer = new byte[8192]; int count;
                        while ((count = input.read(buffer)) != -1) {
                            if (work.cancelled || Session.generation() != work.session
                                    || output.size() + count > MAX_BYTES) throw new java.io.IOException();
                            output.write(buffer, 0, count);
                        }
                        byte[] candidate = output.toByteArray();
                        BitmapFactory.Options bounds = new BitmapFactory.Options(); bounds.inJustDecodeBounds = true;
                        BitmapFactory.decodeByteArray(candidate, 0, candidate.length, bounds);
                        if (bounds.outWidth > 0 && bounds.outHeight > 0 && bounds.outWidth <= 8192 && bounds.outHeight <= 8192)
                            bytes = candidate;
                    }
                }
            }
        } catch (Exception ignored) { /* URLs and responses must never be logged. */ }
        List<Waiter> waiters;
        synchronized (Session.class) {
            synchronized (LOCK) {
                if (work.cancelled || work.session != Session.generation() || ACTIVE.get(work.url) != work) return;
                ACTIVE.remove(work.url);
                waiters = new ArrayList<>(work.waiters);
                work.waiters.clear();
                if (bytes == null) FAILURES.put(work.url, android.os.SystemClock.elapsedRealtime());
                else {
                    CACHE.put(work.url, bytes); cacheBytes += bytes.length;
                    while (CACHE.size() > MAX_CACHE_ITEMS || cacheBytes > MAX_CACHE_BYTES) {
                        Map.Entry<String, byte[]> eldest = CACHE.entrySet().iterator().next();
                        cacheBytes -= eldest.getValue().length; CACHE.remove(eldest.getKey());
                    }
                }
            }
        }
        if (bytes == null || waiters.isEmpty()) return;
        byte[] result = bytes;
        MAIN.post(() -> {
            synchronized (Session.class) {
                if (work.session != Session.generation()) return;
                for (Waiter waiter : waiters) {
                    if (work.url.equals(AudioArtworkSources.get(waiter.mediaId))) waiter.callback.onArtwork(result);
                }
            }
        });
    }

    /** Called under the source registry lock on session change or service shutdown. */
    static void clear() { synchronized (LOCK) { clearLocked(Session.generation()); } }

    static void setClientForTests(@Nullable OkHttpClient client) {
        synchronized (LOCK) { clearLocked(Session.generation()); http = client == null ? DEFAULT_HTTP : client; }
    }

    private static void clearLocked(long nextGeneration) {
        for (Work work : ACTIVE.values()) {
            work.cancelled = true;
            if (work.call != null) work.call.cancel();
            work.waiters.clear();
        }
        ACTIVE.clear(); CACHE.clear(); FAILURES.clear(); cacheBytes = 0;
        WORKERS.getQueue().clear();
        generation = nextGeneration;
    }
}
