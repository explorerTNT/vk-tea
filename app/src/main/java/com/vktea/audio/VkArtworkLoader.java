package com.vktea.audio;

import android.content.Context;
import android.graphics.BitmapFactory;
import android.os.Handler;
import android.os.Looper;
import androidx.annotation.Nullable;
import androidx.media3.common.MediaItem;
import com.vktea.auth.Session;
import com.vktea.audio.catalog.VkAudioError;
import com.vktea.audio.catalog.VkAudioRepository;
import com.vktea.audio.catalog.VkAudioTrack;
import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.util.Collections;
import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.function.BooleanSupplier;
import okhttp3.Call;
import okhttp3.OkHttpClient;
import okhttp3.Request;
import okhttp3.Response;

/** Loads only the current VK cover, without sending VK credentials to image servers. */
public final class VkArtworkLoader implements AutoCloseable {
    public interface Listener { void onArtwork(String mediaId, @Nullable byte[] bytes); }
    private static final int MAX_BYTES = 2 * 1024 * 1024;
    private final Context app;
    private final VkAudioRepository repository;
    private final BooleanSupplier authorized;
    private final Listener listener;
    private final Handler main = new Handler(Looper.getMainLooper());
    private final ExecutorService worker = Executors.newSingleThreadExecutor();
    private final OkHttpClient http = new OkHttpClient.Builder().followRedirects(false).followSslRedirects(false)
            .retryOnConnectionFailure(false).connectTimeout(10, TimeUnit.SECONDS)
            .readTimeout(15, TimeUnit.SECONDS).callTimeout(20, TimeUnit.SECONDS).build();
    @Nullable private VkAudioRepository.Request lookup;
    private final Object callLock = new Object();
    @Nullable private Call call;
    private String current = "";
    private long session = -1;
    private volatile int requestGeneration;
    private volatile boolean closed;

    public VkArtworkLoader(Context context, VkAudioRepository repository, BooleanSupplier authorized, Listener listener) {
        app = context.getApplicationContext();
        this.repository = repository;
        this.authorized = authorized;
        this.listener = listener;
    }

    /** Called on the player thread whenever its current item may have changed. */
    public void select(@Nullable MediaItem item) {
        String id = item == null ? "" : item.mediaId;
        long nextSession = Session.generation();
        if (!closed && id.equals(current) && session == nextSession) return;
        cancel();
        current = id;
        session = nextSession;
        CurrentAudioArtwork.activate(id);
        if (closed || VkAudioIds.apiId(id) == null || !authorized.getAsBoolean()) {
            listener.onArtwork(id, null);
            return;
        }
        byte[] cached = CurrentAudioArtwork.get(id);
        if (cached != null) { listener.onArtwork(id, cached); return; }
        listener.onArtwork(id, null);
        int token = requestGeneration;
        String url = AudioArtworkSources.get(id);
        if (url != null) { fetch(id, url, token, nextSession); return; }
        String apiId = AudioSources.apiId(app, id);
        if (apiId == null) return;
        lookup = repository.getById(Collections.singletonList(apiId), new VkAudioRepository.Callback<List<VkAudioTrack>>() {
            @Override public void onSuccess(List<VkAudioTrack> tracks) {
                if (!valid(id, token, nextSession) || tracks == null) return;
                for (VkAudioTrack track : tracks) {
                    if (track != null && id.equals(track.mediaId()) && !track.artworkUrl.isEmpty()) {
                        if (AudioArtworkSources.remember(id, track.artworkUrl, nextSession))
                            fetch(id, track.artworkUrl, token, nextSession);
                        return;
                    }
                }
            }
            @Override public void onError(VkAudioError ignored) { /* Artwork is optional. */ }
        });
    }

    private void fetch(String id, String url, int token, long expectedSession) {
        if (!AudioArtworkSources.safeUrl(url) || !valid(id, token, expectedSession)) return;
        worker.execute(() -> {
            byte[] bytes = null;
            try {
                Call pending = http.newCall(new Request.Builder().url(url).get().build());
                synchronized (callLock) {
                    if (closed || token != requestGeneration) return;
                    call = pending;
                }
                try (Response response = pending.execute()) {
                    if (response.isSuccessful() && response.body() != null
                            && response.body().contentLength() <= MAX_BYTES) {
                        try (InputStream input = response.body().byteStream(); ByteArrayOutputStream output = new ByteArrayOutputStream()) {
                            byte[] buffer = new byte[8192]; int count;
                            while ((count = input.read(buffer)) != -1) {
                                if (Thread.currentThread().isInterrupted() || output.size() + count > MAX_BYTES) throw new java.io.IOException();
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
            } catch (Exception ignored) { /* Never log signed URLs or server responses. */ }
            finally { synchronized (callLock) { if (token == requestGeneration) call = null; } }
            byte[] result = bytes;
            main.post(() -> {
                if (!valid(id, token, expectedSession)) return;
                CurrentAudioArtwork.publish(id, expectedSession, result);
                listener.onArtwork(id, result);
            });
        });
    }

    private boolean valid(String id, int token, long expectedSession) {
        return !closed && token == requestGeneration && id.equals(current)
                && expectedSession == Session.generation() && authorized.getAsBoolean();
    }

    private void cancel() {
        Call pending;
        synchronized (callLock) { requestGeneration++; pending = call; call = null; }
        if (lookup != null) { lookup.cancel(); lookup = null; }
        if (pending != null) pending.cancel();
    }

    @Override public void close() {
        closed = true;
        cancel();
        current = "";
        CurrentAudioArtwork.activate(null);
        worker.shutdownNow();
    }
}
