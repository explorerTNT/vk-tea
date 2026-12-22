package com.vktea.audio;

import android.content.Context;
import android.content.SharedPreferences;
import android.content.UriPermission;
import android.net.Uri;
import android.os.Bundle;

import androidx.annotation.Nullable;
import androidx.media3.common.MediaItem;
import androidx.media3.common.MediaMetadata;
import androidx.media3.common.Player;
import androidx.media3.common.util.UnstableApi;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.net.URI;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.HashSet;

/** Persists stable VK identities and explicitly granted local documents, never network URLs. */
@UnstableApi
final class AudioQueueStore {
    private static final String PREFS = "audio_queue";
    static final int MAX_ITEMS = 2000;
    private final SharedPreferences prefs;
    private final LocalAccess localAccess;

    interface LocalAccess { Set<Uri> persistedReadUris(); }

    static final class Result {
        final int excluded;
        final int unavailable;
        final boolean failed;
        Result(int excluded, int unavailable) { this(excluded, unavailable, false); }
        Result(int excluded, int unavailable, boolean failed) {
            this.excluded = excluded; this.unavailable = unavailable; this.failed = failed;
        }
    }

    AudioQueueStore(Context context) {
        this(context, () -> {
            Set<Uri> granted = new HashSet<>();
            for (UriPermission permission : context.getContentResolver().getPersistedUriPermissions()) {
                if (permission.isReadPermission()) granted.add(permission.getUri());
            }
            return granted;
        });
    }

    AudioQueueStore(Context context, LocalAccess localAccess) {
        prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
        this.localAccess = localAccess;
    }

    Result save(Player player, String account) {
        if (account == null || account.isEmpty()) { clear(); return new Result(0, 0); }
        int excluded = 0;
        try {
            Set<Uri> grants = null;
            JSONArray items = new JSONArray();
            int count = player.getMediaItemCount();
            if (count > MAX_ITEMS) return new Result(count, 0, true);
            int selected = player.getCurrentMediaItemIndex();
            int mapped = -1, next = -1;
            for (int i = 0; i < count; i++) {
                MediaItem item = player.getMediaItemAt(i);
                JSONObject row = new JSONObject();
                if (VkAudioIds.isVk(item)) {
                    row.put("kind", "vk");
                    row.put("id", item.mediaId);
                } else {
                    Uri uri = item.localConfiguration == null ? null : item.localConfiguration.uri;
                    if (!safeContent(uri)) { excluded++; continue; }
                    if (grants == null) grants = localAccess.persistedReadUris();
                    if (!grants.contains(uri)) { excluded++; continue; }
                    row.put("kind", "local");
                    row.put("uri", uri.toString());
                }
                if (i == selected) mapped = items.length();
                if (i > selected && next < 0) next = items.length();
                row.put("title", safeText(item.mediaMetadata.title));
                row.put("artist", safeText(item.mediaMetadata.artist));
                row.put("duration", AudioUi.duration(item));
                row.put("playable", !Boolean.FALSE.equals(item.mediaMetadata.isPlayable));
                items.put(row);
            }
            boolean retained = mapped >= 0;
            if (!retained) mapped = next >= 0 ? next : Math.max(0, items.length() - 1);
            JSONObject state = new JSONObject();
            state.put("version", 2);
            state.put("account", account);
            state.put("items", items);
            state.put("excluded", excluded);
            state.put("index", mapped);
            state.put("position", retained ? Math.max(0, player.getCurrentPosition()) : 0);
            state.put("repeat", player.getRepeatMode());
            state.put("shuffle", player.getShuffleModeEnabled());
            prefs.edit().putString("state", state.toString()).apply();
            return new Result(excluded, 0);
        } catch (JSONException | RuntimeException ignored) { return new Result(excluded, 0, true); }
    }

    Result restore(Player player, @Nullable String account) {
        if (account == null || account.isEmpty()) return new Result(0, 0);
        int unavailable = 0;
        try {
            String raw = prefs.getString("state", null);
            if (raw == null) return new Result(0, 0);
            Set<Uri> grants = null;
            JSONObject state = new JSONObject(raw);
            int version = state.optInt("version");
            if ((version != 1 && version != 2) || !account.equals(state.optString("account"))) return new Result(0, 0);
            JSONArray rows = state.getJSONArray("items");
            if (rows.length() > MAX_ITEMS) throw new JSONException("Too many items");
            int excluded = version == 2 ? Math.max(0, state.optInt("excluded")) : 0;
            int originalIndex = state.optInt("index", 0);
            if (originalIndex < 0 || originalIndex >= rows.length()) originalIndex = 0;
            int mapped = -1, next = -1;
            List<MediaItem> items = new ArrayList<>();
            for (int i = 0; i < rows.length(); i++) {
                JSONObject row = rows.getJSONObject(i);
                String kind = version == 1 ? "vk" : row.getString("kind");
                MediaItem.Builder builder = new MediaItem.Builder();
                if ("vk".equals(kind)) {
                    String id = row.getString("id");
                    if (VkAudioIds.apiId(id) == null) throw new JSONException("Invalid ID");
                    builder.setMediaId(id);
                } else if ("local".equals(kind)) {
                    Uri uri = Uri.parse(row.getString("uri"));
                    if (!safeContent(uri)) throw new JSONException("Invalid document");
                    if (grants == null) grants = localAccess.persistedReadUris();
                    if (!grants.contains(uri)) { unavailable++; continue; }
                    builder.setMediaId(AudioUi.mediaId(uri)).setUri(uri);
                } else throw new JSONException("Invalid source");
                if (i == originalIndex) mapped = items.size();
                if (i > originalIndex && next < 0) next = items.size();
                Bundle extras = new Bundle();
                extras.putLong(AudioUi.EXTRA_DURATION_MS, Math.max(0, row.optLong("duration")));
                items.add(builder.setMediaMetadata(new MediaMetadata.Builder()
                        .setTitle(safeText(row.optString("title", "")))
                        .setArtist(safeText(row.optString("artist", "")))
                        .setIsPlayable(row.optBoolean("playable", true)).setMediaType(MediaMetadata.MEDIA_TYPE_MUSIC)
                        .setExtras(extras).build()).build());
            }
            if (items.isEmpty()) return new Result(excluded, unavailable);
            boolean retained = mapped >= 0;
            if (!retained) mapped = next >= 0 ? next : items.size() - 1;
            int repeat = state.optInt("repeat", Player.REPEAT_MODE_OFF);
            if (repeat < Player.REPEAT_MODE_OFF || repeat > Player.REPEAT_MODE_ALL) repeat = Player.REPEAT_MODE_OFF;
            player.setPlayWhenReady(false);
            player.setMediaItems(items, mapped, retained ? Math.max(0, state.optLong("position")) : 0);
            player.setRepeatMode(repeat);
            player.setShuffleModeEnabled(state.optBoolean("shuffle"));
            return new Result(excluded, unavailable);
        } catch (JSONException ignored) {
            clear();
            return new Result(0, unavailable, true);
        } catch (RuntimeException ignored) {
            // A transient permissions or player error must not destroy a valid snapshot.
            return new Result(0, unavailable, true);
        }
    }

    private static boolean safeContent(@Nullable Uri uri) {
        if (uri == null) return false;
        try {
            URI parsed = new URI(uri.toString());
            return "content".equals(parsed.getScheme()) && !parsed.isOpaque()
                    && parsed.getRawAuthority() != null && !parsed.getRawAuthority().isEmpty()
                    && parsed.getRawUserInfo() == null && parsed.getRawQuery() == null && parsed.getRawFragment() == null;
        } catch (Exception ignored) { return false; }
    }

    void clear() { prefs.edit().clear().apply(); }
    private static String safeText(@Nullable CharSequence value) {
        String text = value == null ? "" : value.toString();
        if (text.contains("://") || text.matches("(?is).*(access_token|token|secret|signature|sig|key)\\s*=.*")) return "";
        return text.length() <= 4096 ? text : text.substring(0, 4096);
    }
}
