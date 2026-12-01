package com.vktea.photos;

import android.content.Context;
import android.content.SharedPreferences;
import android.os.Handler;
import android.os.Looper;

import com.vktea.api.VKApi;
import com.vktea.auth.Session;

import org.json.JSONObject;

import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.HashSet;
import java.util.Set;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.BooleanSupplier;

/** One confirmed album mutation at a time; unknown outcomes require reconciliation. */
final class PhotoAlbumMutations {
    enum Result { SUCCESS, INVALID, BUSY, BLOCKED_UNKNOWN, UNKNOWN, SESSION_CHANGED }
    enum State { READY, IN_FLIGHT, UNKNOWN }
    interface Callback { void complete(Result result); }
    interface Transport {
        void send(Context context, String method, String params, VKApi.Callback callback, BooleanSupplier guard);
    }
    private static final Handler MAIN = new Handler(Looper.getMainLooper());
    private static final Object LOCK = new Object();
    private static final Set<String> ACTIVE = new HashSet<>();
    private static final String PREFS = "photo_album_mutation_guard";
    static Transport transport = VKApi::mutateGuarded;

    private PhotoAlbumMutations() { }

    static void create(Context context, String title, String description, Callback callback) {
        submit(context, 0, title, description, "photos.createAlbum", callback);
    }
    static void edit(Context context, long albumId, String title, String description, Callback callback) {
        submit(context, albumId, title, description, "photos.editAlbum", callback);
    }
    static void delete(Context context, long albumId, Callback callback) {
        submit(context, albumId, null, null, "photos.deleteAlbum", callback);
    }

    static State state(Context context, long albumId) {
        Session.Snapshot snapshot = Session.snapshot(context);
        if (!validAccount(snapshot) || albumId < 0) return State.UNKNOWN;
        String key = key(snapshot.userId, albumId);
        synchronized (LOCK) {
            if (ACTIVE.contains(key)) return State.IN_FLIGHT;
            return prefs(context).getBoolean(key, false) ? State.UNKNOWN : State.READY;
        }
    }

    /** Call only after the user checks the current VK state and explicitly acknowledges uncertainty. */
    static boolean acknowledge(Context context, long albumId) {
        Session.Snapshot snapshot = Session.snapshot(context);
        if (!validAccount(snapshot) || albumId < 0) return false;
        String key = key(snapshot.userId, albumId);
        synchronized (LOCK) {
            if (ACTIVE.contains(key) || snapshot.generation != Session.generation()) return false;
            return prefs(context).edit().remove(key).commit();
        }
    }

    private static void submit(Context context, long albumId, String title, String description,
                               String method, Callback callback) {
        if (callback == null) throw new IllegalArgumentException("Callback required");
        Context app = context.getApplicationContext();
        Session.Snapshot session = Session.snapshot(app);
        boolean create = "photos.createAlbum".equals(method);
        boolean delete = "photos.deleteAlbum".equals(method);
        if (!validAccount(session) || (create ? albumId != 0 : albumId <= 0)
                || (!delete && (title == null || title.trim().isEmpty() || title.length() > 255
                || (create && description == null) || (description != null && description.length() > 2048)))) {
            deliver(callback, Result.INVALID);
            return;
        }
        String key = key(session.userId, albumId);
        synchronized (LOCK) {
            if (session.generation != Session.generation()) { deliver(callback, Result.SESSION_CHANGED); return; }
            if (ACTIVE.contains(key)) { deliver(callback, Result.BUSY); return; }
            if (prefs(app).getBoolean(key, false)) { deliver(callback, Result.BLOCKED_UNKNOWN); return; }
            if (!prefs(app).edit().putBoolean(key, true).commit()) { deliver(callback, Result.UNKNOWN); return; }
            ACTIVE.add(key);
        }
        String params = create ? "" : "album_id=" + albumId;
        if (!delete) {
            if (!params.isEmpty()) params += "&";
            params += "title=" + encode(title.trim());
            if (description != null) params += "&description=" + encode(description);
            if (!create) params += "&owner_id=" + session.userId;
        }
        AtomicBoolean completed = new AtomicBoolean();
        VKApi.Callback response = new VKApi.Callback() {
            private void finish(Result outcome) {
                if (!completed.compareAndSet(false, true)) return;
                synchronized (LOCK) {
                    ACTIVE.remove(key);
                    // Retain a marker for every malformed response, transport failure or account change.
                    if (outcome == Result.SUCCESS) prefs(app).edit().remove(key).commit();
                }
                deliver(callback, outcome);
            }
            @Override public void success(JSONObject root) {
                if (session.generation != Session.generation()) { finish(Result.SESSION_CHANGED); return; }
                Object value = root == null ? null : root.opt("response");
                boolean valid;
                if (create) {
                    JSONObject album = value instanceof JSONObject ? (JSONObject) value : null;
                    valid = album != null && album.optLong("id", 0) > 0
                            && Long.toString(album.optLong("owner_id", 0)).equals(session.userId);
                } else valid = (value instanceof Integer || value instanceof Long)
                        && ((Number) value).longValue() == 1L;
                finish(valid ? Result.SUCCESS : Result.UNKNOWN);
            }
            @Override public void error(Exception error) {
                finish(session.generation != Session.generation() ? Result.SESSION_CHANGED : Result.UNKNOWN);
            }
        };
        try {
            transport.send(app, method, params, response, () -> session.generation == Session.generation());
        } catch (RuntimeException error) { response.error(error); }
    }

    private static boolean validAccount(Session.Snapshot session) {
        if (session == null || session.token == null || session.token.isEmpty() || session.userId == null
                || !session.userId.matches("[1-9][0-9]{0,18}")) return false;
        try { return Long.parseLong(session.userId) > 0; } catch (NumberFormatException ignored) { return false; }
    }
    private static String key(String account, long albumId) {
        try {
            byte[] digest = MessageDigest.getInstance("SHA-256").digest((account + ":" + albumId).getBytes(StandardCharsets.UTF_8));
            StringBuilder result = new StringBuilder();
            for (byte b : digest) result.append(String.format(java.util.Locale.ROOT, "%02x", b & 255));
            return result.toString();
        } catch (java.security.NoSuchAlgorithmException impossible) { throw new AssertionError(impossible); }
    }
    private static String encode(String value) {
        try { return URLEncoder.encode(value, "UTF-8"); }
        catch (java.io.UnsupportedEncodingException impossible) { throw new AssertionError(impossible); }
    }
    private static SharedPreferences prefs(Context context) {
        return context.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
    }
    private static void deliver(Callback callback, Result result) { MAIN.post(() -> callback.complete(result)); }
}
