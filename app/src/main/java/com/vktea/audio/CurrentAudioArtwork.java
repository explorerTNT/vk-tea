package com.vktea.audio;

import androidx.annotation.Nullable;
import com.vktea.auth.Session;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.concurrent.CopyOnWriteArraySet;

/** Bounded in-memory cover cache; it never exposes or stores a CDN URL. */
public final class CurrentAudioArtwork {
    private static final int MAX_BYTES = 2 * 1024 * 1024;
    private static final CopyOnWriteArraySet<Runnable> LISTENERS = new CopyOnWriteArraySet<>();
    private static final LinkedHashMap<String, byte[]> CACHE = new LinkedHashMap<String, byte[]>(4, .75f, true) {
        @Override protected boolean removeEldestEntry(Map.Entry<String, byte[]> eldest) { return size() > 4; }
    };
    private static long generation = -1;
    private static String current = "";
    private CurrentAudioArtwork() { }

    public static void addListener(Runnable listener) { if (listener != null) LISTENERS.add(listener); }
    public static void removeListener(Runnable listener) { LISTENERS.remove(listener); }

    @Nullable public static synchronized byte[] get(@Nullable String mediaId) {
        refresh();
        byte[] bytes = mediaId != null && mediaId.equals(current) ? CACHE.get(mediaId) : null;
        return bytes == null ? null : bytes.clone();
    }

    static void activate(@Nullable String mediaId) {
        synchronized (CurrentAudioArtwork.class) { refresh(); current = mediaId == null ? "" : mediaId; }
        notifyListeners();
    }

    static void publish(String mediaId, long session, @Nullable byte[] bytes) {
        synchronized (CurrentAudioArtwork.class) {
            refresh();
            if (session != generation || !mediaId.equals(current)) return;
            if (bytes == null || bytes.length == 0 || bytes.length > MAX_BYTES) CACHE.remove(mediaId);
            else CACHE.put(mediaId, bytes.clone());
        }
        notifyListeners();
    }

    /** Drop all account-scoped bytes immediately; UI callbacks run later on main. */
    public static void clear() {
        synchronized (CurrentAudioArtwork.class) {
            CACHE.clear();
            current = "";
            generation = Session.generation();
        }
        new android.os.Handler(android.os.Looper.getMainLooper()).post(CurrentAudioArtwork::notifyListeners);
    }

    private static void refresh() {
        long session = Session.generation();
        if (generation != session) { CACHE.clear(); current = ""; generation = session; }
    }

    private static void notifyListeners() { for (Runnable listener : LISTENERS) listener.run(); }
}
