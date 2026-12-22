package com.vktea.audio;

import com.vktea.auth.Session;

import java.net.URI;
import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;

/** Short-lived, account-scoped VK cover URLs; never persisted or exposed through MediaSession. */
public final class AudioArtworkSources {
    private static final int MAX_ENTRIES = 1000;
    private static long generation = -1;
    private static final LinkedHashMap<String, String> SOURCES = new LinkedHashMap<String, String>(16, .75f, true) {
        @Override protected boolean removeEldestEntry(Map.Entry<String, String> eldest) { return size() > MAX_ENTRIES; }
    };

    private AudioArtworkSources() { }

    public static boolean safeUrl(String raw) {
        if (raw == null || raw.isEmpty() || raw.length() > 4096) return false;
        try {
            URI uri = new URI(raw);
            String host = uri.getHost();
            if (!"https".equalsIgnoreCase(uri.getScheme()) || uri.isOpaque() || host == null
                    || uri.getRawUserInfo() != null || uri.getRawFragment() != null
                    || (uri.getPort() != -1 && uri.getPort() != 443)) return false;
            host = host.toLowerCase(Locale.ROOT);
            return host.equals("userapi.com") || host.endsWith(".userapi.com")
                    || host.equals("vk-cdn.net") || host.endsWith(".vk-cdn.net")
                    || host.equals("vkuseraudio.net") || host.endsWith(".vkuseraudio.net");
        } catch (Exception ignored) { return false; }
    }

    public static void remember(String mediaId, String url) {
        remember(mediaId, url, Session.generation());
    }

    /** Serialize the generation check with Session.save/clear before taking our cache lock. */
    public static boolean remember(String mediaId, String url, long expectedSession) {
        if (VkAudioIds.apiId(mediaId) == null || !safeUrl(url)) return false;
        synchronized (Session.class) {
            if (expectedSession != Session.generation()) return false;
            synchronized (AudioArtworkSources.class) {
                refreshSession();
                SOURCES.put(mediaId, url);
                return true;
            }
        }
    }

    public static synchronized void clear() {
        SOURCES.clear();
        generation = Session.generation();
        AudioListArtwork.clear();
    }

    static synchronized String get(String mediaId) {
        refreshSession();
        return SOURCES.get(mediaId);
    }

    private static void refreshSession() {
        long current = Session.generation();
        if (generation != current) { SOURCES.clear(); generation = current; }
    }
}
