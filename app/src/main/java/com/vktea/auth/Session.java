package com.vktea.auth;

import android.content.Context;
import android.content.SharedPreferences;

public class Session {

    private static final java.util.concurrent.atomic.AtomicLong GENERATION = new java.util.concurrent.atomic.AtomicLong();
    private static final java.util.concurrent.CopyOnWriteArraySet<Runnable> CHANGE_LISTENERS =
            new java.util.concurrent.CopyOnWriteArraySet<>();

    private static final String PREFS = "session";
    private static final String KEY_TOKEN = "access_token";
    private static final String KEY_USER_ID = "user_id";
    private static final String KEY_SECRET = "secret";
    private static final String AUDIO_RETIRE_PREFIX = "audio_retire_";
    private static volatile boolean persistenceFault;

    public static void save(Context context, String token, String userId) {
        save(context, token, userId, null);
    }

    public static synchronized void save(Context context, String token, String userId, String secret) {
        if (persistenceFault) throw new IllegalStateException("Session storage unavailable");
        String previousUser = getUserId(context);
        SharedPreferences.Editor edit = prefs(context).edit()
                .putString(KEY_TOKEN, token)
                .putString(KEY_USER_ID, userId)
                .putString(KEY_SECRET, secret != null ? secret : "");
        if (previousUser != null && !previousUser.isEmpty() && !previousUser.equals(userId)) {
            edit.putBoolean(AUDIO_RETIRE_PREFIX + audioAccountHash(previousUser), true);
        }
        boolean persisted = edit.commit();
        GENERATION.incrementAndGet();
        com.vktea.audio.AudioArtworkSources.clear();
        com.vktea.audio.CurrentAudioArtwork.clear();
        if (!persisted) failClosed(context);
        com.vktea.msg.MessageNotificationScheduler.sessionChanged(context);
        com.vktea.audio.AudioWidgetProvider.clear(context);
        com.vktea.msg.MessageLongPoll.sessionChanged();
        if (previousUser != null && !previousUser.equals(userId)) {
            clearAudioData(context);
            com.vktea.friends.FriendsDiskCache.clear(context);
            com.vktea.groups.GroupsDiskCache.clear(context);
            com.vktea.msg.DialogsDiskCache.clear(context);
        }
        com.vktea.audio.AudioSources.clearPrivateAccess();
        notifyChangeListeners();
    }

    public static boolean isAuthorized(Context context) {
        return !persistenceFault && prefs(context).contains(KEY_TOKEN);
    }

    public static String getToken(Context context) {
        return persistenceFault ? null : prefs(context).getString(KEY_TOKEN, null);
    }

    public static String getUserId(Context context) {
        return persistenceFault ? null : prefs(context).getString(KEY_USER_ID, null);
    }

    public static String getSecret(Context context) {
        return persistenceFault ? null : prefs(context).getString(KEY_SECRET, null);
    }

    public static synchronized void clear(Context context) {
        if (persistenceFault) throw new IllegalStateException("Session storage unavailable");
        String previousUser = getUserId(context);
        SharedPreferences.Editor edit = prefs(context).edit().remove(KEY_TOKEN).remove(KEY_USER_ID).remove(KEY_SECRET);
        if (previousUser != null && !previousUser.isEmpty()) {
            edit.putBoolean(AUDIO_RETIRE_PREFIX + audioAccountHash(previousUser), true);
        }
        boolean persisted = edit.commit();
        GENERATION.incrementAndGet();
        com.vktea.audio.AudioArtworkSources.clear();
        com.vktea.audio.CurrentAudioArtwork.clear();
        if (!persisted) failClosed(context);
        com.vktea.msg.MessageNotificationScheduler.sessionChanged(context);
        com.vktea.audio.AudioWidgetProvider.clear(context);
        com.vktea.msg.MessageLongPoll.sessionChanged();
        clearAudioData(context);
        com.vktea.friends.FriendsDiskCache.clear(context);
        com.vktea.groups.GroupsDiskCache.clear(context);
        com.vktea.msg.DialogsDiskCache.clear(context);
        com.vktea.api.VKApi.clearCache(context);
        com.vktea.audio.AudioSources.clearPrivateAccess();
        notifyChangeListeners();
    }

    @androidx.annotation.OptIn(markerClass = androidx.media3.common.util.UnstableApi.class)
    private static void clearAudioData(Context context) {
        com.vktea.audio.AudioPlayback.stop(context);
        com.vktea.audio.AudioOfflineCache.cancelAll();
        context.getSharedPreferences("audio_queue", Context.MODE_PRIVATE).edit().clear().apply();
        com.vktea.audio.AudioOfflineCache.resumeRetired(context);
    }

    public static String audioAccountHash(String account) {
        try {
            byte[] bytes = java.security.MessageDigest.getInstance("SHA-256")
                    .digest(account.getBytes(java.nio.charset.StandardCharsets.UTF_8));
            StringBuilder value = new StringBuilder();
            for (byte b : bytes) value.append(String.format(java.util.Locale.ROOT, "%02x", b & 255));
            return value.toString();
        } catch (java.security.NoSuchAlgorithmException impossible) { throw new IllegalStateException(impossible); }
    }

    public static boolean audioCleanupPending(Context context, String hash) {
        return persistenceFault || prefs(context).getBoolean(AUDIO_RETIRE_PREFIX + hash, false);
    }

    public static boolean storageUnavailable() { return persistenceFault; }

    @androidx.annotation.OptIn(markerClass = androidx.media3.common.util.UnstableApi.class)
    private static void failClosed(Context context) {
        persistenceFault = true;
        com.vktea.msg.MessageNotificationScheduler.sessionChanged(context);
        com.vktea.groups.GroupsDiskCache.clear(context);
        com.vktea.msg.DialogsDiskCache.clear(context);
        com.vktea.audio.AudioWidgetProvider.clear(context);
        com.vktea.msg.MessageLongPoll.sessionChanged();
        com.vktea.audio.AudioPlayback.stop(context);
        com.vktea.audio.AudioSources.clearPrivateAccess();
        notifyChangeListeners();
        throw new IllegalStateException("Could not persist session change");
    }

    public static java.util.Set<String> pendingAudioCleanups(Context context) {
        java.util.Set<String> result = new java.util.HashSet<>();
        for (String key : prefs(context).getAll().keySet()) {
            if (key.startsWith(AUDIO_RETIRE_PREFIX)) {
                String hash = key.substring(AUDIO_RETIRE_PREFIX.length());
                if (hash.matches("[0-9a-f]{64}") && prefs(context).getBoolean(key, false)) result.add(hash);
            }
        }
        return result;
    }

    public static synchronized boolean finishAudioCleanup(Context context, String hash) {
        if (persistenceFault) return false;
        boolean saved = prefs(context).edit().remove(AUDIO_RETIRE_PREFIX + hash).commit();
        if (!saved) prefs(context).edit().putBoolean(AUDIO_RETIRE_PREFIX + hash, true).apply();
        return saved;
    }

    private static SharedPreferences prefs(Context context) {
        return context.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
    }

    public static long generation() { return GENERATION.get(); }

    /** Listeners must be removed by their owner when it is cleared. */
    public static void addChangeListener(Runnable listener) {
        if (listener != null) CHANGE_LISTENERS.add(listener);
    }

    public static void removeChangeListener(Runnable listener) {
        if (listener != null) CHANGE_LISTENERS.remove(listener);
    }

    private static void notifyChangeListeners() {
        if (CHANGE_LISTENERS.isEmpty()) return;
        new android.os.Handler(android.os.Looper.getMainLooper()).post(() -> {
            for (Runnable listener : CHANGE_LISTENERS) {
                try { listener.run(); }
                catch (RuntimeException ignored) {
                    android.util.Log.e("VKTea", "Session listener failed");
                }
            }
        });
    }

    public static final class Snapshot {
        public final String token, secret, userId;
        public final long generation;
        private Snapshot(String token, String secret, String userId, long generation) {
            this.token = token; this.secret = secret; this.userId = userId; this.generation = generation;
        }
    }

    public static synchronized Snapshot snapshot(Context context) {
        if (persistenceFault) return new Snapshot(null, null, null, GENERATION.get());
        SharedPreferences values = prefs(context);
        return new Snapshot(values.getString(KEY_TOKEN, null), values.getString(KEY_SECRET, null),
                values.getString(KEY_USER_ID, null), GENERATION.get());
    }
}
