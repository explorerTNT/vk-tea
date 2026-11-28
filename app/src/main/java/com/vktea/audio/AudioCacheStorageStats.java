package com.vktea.audio;

import android.content.Context;
import android.os.Handler;
import android.os.Looper;

import com.vktea.auth.Session;

import org.json.JSONObject;

import java.io.File;
import java.io.FileInputStream;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.LinkedHashSet;
import java.util.Locale;
import java.util.Set;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/** Read-only, approximate storage information. No cache or playback lock is held during I/O. */
final class AudioCacheStorageStats {
    static final long LIMIT = 512L * 1024 * 1024;
    private static final ExecutorService WORKER = Executors.newSingleThreadExecutor(r -> {
        Thread thread = new Thread(r, "vk-tea-audio-storage-stats");
        thread.setDaemon(true);
        return thread;
    });

    interface Callback { void completed(Result result); }
    static final class Result {
        final long bytes;
        final int tracks;
        final boolean incomplete, sessionChanged;
        Result(long bytes, int tracks, boolean incomplete, boolean sessionChanged) {
            this.bytes = bytes; this.tracks = tracks; this.incomplete = incomplete; this.sessionChanged = sessionChanged;
        }
    }

    private AudioCacheStorageStats() { }

    static void load(Context context, Callback callback) {
        Context app = context.getApplicationContext();
        Session.Snapshot session = Session.snapshot(app);
        Handler main = new Handler(Looper.getMainLooper());
        WORKER.execute(() -> {
            Result result = inspect(app, session);
            main.post(() -> callback.completed(result));
        });
    }

    static Result inspect(Context context, Session.Snapshot expected) {
        if (!current(context, expected)) return new Result(0, 0, false, true);
        File base = context.getNoBackupFilesDir();
        File root = new File(base, "offline_audio");
        File dir = new File(root, hash(expected.userId));
        if (!safeChild(base, root) || !safeChild(root, dir)) return new Result(0, 0, true, false);
        File[] entries = dir.listFiles();
        if (entries == null) return new Result(0, 0, dir.exists(), !current(context, expected));
        Set<String> prefixes = new LinkedHashSet<>();
        for (File entry : entries) {
            String name = entry.getName();
            if (name.matches("[0-9a-f]{64}\\.(audio|hls|json)")) prefixes.add(name.substring(0, 64));
        }
        long bytes = 0;
        int tracks = 0;
        boolean incomplete = false;
        int[] budget = {100_000};
        for (String prefix : prefixes) {
            if (!current(context, expected)) return new Result(0, 0, false, true);
            File audio = new File(dir, prefix + ".audio"), hls = new File(dir, prefix + ".hls");
            File meta = new File(dir, prefix + ".json");
            long a = safeSize(dir, audio, 0, budget), h = safeSize(dir, hls, 0, budget);
            if (a < 0 || h < 0 || !safeChild(dir, meta)) { incomplete = true; continue; }
            if (Long.MAX_VALUE - bytes < a || Long.MAX_VALUE - bytes - a < h) { incomplete = true; break; }
            bytes += a + h;
            if (validMetadata(meta, prefix) && (audio.isFile() && a > 0 || HlsOfflineDownloader.valid(hls))) tracks++;
        }
        return current(context, expected) ? new Result(bytes, tracks, incomplete, false) : new Result(0, 0, false, true);
    }

    private static boolean current(Context context, Session.Snapshot session) {
        return session.userId != null && !session.userId.isEmpty() && session.token != null && !session.token.isEmpty()
                && session.generation == Session.generation() && session.userId.equals(Session.getUserId(context))
                && session.token.equals(Session.getToken(context));
    }

    private static boolean validMetadata(File file, String prefix) {
        try {
            if (!file.isFile() || file.length() <= 0 || file.length() > 65536) return false;
            byte[] bytes = new byte[(int) file.length()];
            try (FileInputStream input = new FileInputStream(file)) {
                int position = 0, n;
                while (position < bytes.length && (n = input.read(bytes, position, bytes.length - position)) > 0) position += n;
                if (position != bytes.length) return false;
            }
            String id = new JSONObject(new String(bytes, StandardCharsets.UTF_8)).getString("id");
            return VkAudioIds.apiId(id) != null && hash(id).equals(prefix);
        } catch (Exception ignored) { return false; }
    }

    private static boolean safeChild(File parent, File child) {
        try { return child.getCanonicalFile().equals(new File(parent.getCanonicalFile(), child.getName()).getAbsoluteFile()); }
        catch (java.io.IOException | SecurityException ignored) { return false; }
    }

    private static long safeSize(File parent, File node, int depth, int[] budget) {
        if (--budget[0] < 0 || depth > 32 || !safeChild(parent, node)) return -1;
        if (!node.exists()) return 0;
        if (node.isFile()) return node.length();
        File[] children = node.listFiles();
        if (!node.isDirectory() || children == null) return -1;
        long result = 0;
        for (File child : children) {
            long size = safeSize(node, child, depth + 1, budget);
            if (size < 0 || Long.MAX_VALUE - result < size) return -1;
            result += size;
        }
        return result;
    }

    private static String hash(String value) {
        try {
            byte[] data = MessageDigest.getInstance("SHA-256").digest(value.getBytes(StandardCharsets.UTF_8));
            StringBuilder text = new StringBuilder();
            for (byte b : data) text.append(String.format(Locale.ROOT, "%02x", b & 255));
            return text.toString();
        } catch (java.security.NoSuchAlgorithmException impossible) { throw new IllegalStateException(impossible); }
    }
}
