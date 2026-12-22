package com.vktea.ui;

import com.vktea.audio.catalog.VkAudioTrack;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;

/** Local, account-scoped hints from metadata already returned by VK. */
final class AudioSearchSuggestions {
    private AudioSearchSuggestions() { }

    static List<String> select(List<VkAudioTrack> tracks, String query, int limit) {
        String normalized = query == null ? "" : query.trim().toLowerCase(Locale.ROOT);
        LinkedHashMap<String, String> unique = new LinkedHashMap<>();
        if (tracks != null && !normalized.isEmpty() && limit > 0) {
            for (VkAudioTrack track : tracks) {
                if (track == null) continue;
                add(unique, track.artist, normalized);
                add(unique, track.title, normalized);
                if (unique.size() >= limit) break;
            }
        }
        List<String> results = new ArrayList<>(unique.values());
        return results.size() <= limit ? results : new ArrayList<>(results.subList(0, limit));
    }

    private static void add(LinkedHashMap<String, String> values, String raw, String query) {
        if (raw == null) return;
        String value = raw.trim();
        String key = value.toLowerCase(Locale.ROOT);
        if (!value.isEmpty() && key.contains(query) && !key.equals(query)) values.putIfAbsent(key, value);
    }
}
