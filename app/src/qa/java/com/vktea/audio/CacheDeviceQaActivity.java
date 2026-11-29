package com.vktea.audio;

import android.app.Activity;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.system.Os;
import android.widget.TextView;
import com.vktea.auth.Session;

import java.io.File;
import java.io.FileOutputStream;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.Locale;

/** Offline-only device check. Every file belongs to the isolated QA package. */
public final class CacheDeviceQaActivity extends Activity {
    private TextView result;
    @Override protected void onCreate(Bundle state) {
        super.onCreate(state);
        result = new TextView(this);
        result.setTextSize(18);
        result.setPadding(24, 24, 24, 24);
        setContentView(result);
        try {
            String run = Long.toString(System.nanoTime());
            String ownHash = hash("synthetic-own-" + run);
            String otherHash = hash("synthetic-other-" + run);
            File root = new File(getNoBackupFilesDir(), "offline_audio");
            File own = new File(root, ownHash);
            File other = new File(root, otherHash);
            File outside = new File(getFilesDir(), "synthetic-sentinel-" + run);
            require(own.mkdirs() && other.mkdirs() && outside.mkdirs(), "fixture setup");
            File ownFile = new File(own, "track.audio");
            File otherFile = new File(other, "other.audio");
            File sentinel = new File(outside, "protected");
            write(ownFile); write(otherFile); write(sentinel);
            require(AudioCacheTreeCleaner.deleteAccount(this, ownHash), "normal deletion");
            require(!own.exists() && otherFile.isFile() && sentinel.isFile(), "account isolation");

            require(own.mkdir(), "symlink fixture setup");
            Os.symlink(outside.getAbsolutePath(), new File(own, "external-link").getAbsolutePath());
            require(!AudioCacheTreeCleaner.deleteAccount(this, ownHash), "symlink rejected");
            require(sentinel.isFile() && otherFile.isFile(), "external data retained");
            runLeaseScenario(root, otherFile, sentinel, run);
        } catch (Exception error) {
            fail(error);
        }
    }

    private void runLeaseScenario(File root, File otherFile, File sentinel, String run) throws Exception {
        String account = Long.toString(Math.abs(System.nanoTime()));
        String mediaId = "vk-audio:41_1";
        Session.save(this, "synthetic-qa-token-" + run, account);
        File accountDir = new File(root, Session.audioAccountHash(account));
        require(accountDir.mkdirs(), "lease fixture setup");
        String prefix = hash(mediaId);
        write(new File(accountDir, prefix + ".audio"));
        try (FileOutputStream output = new FileOutputStream(new File(accountDir, prefix + ".json"))) {
            output.write(("{\"id\":\"" + mediaId + "\"}").getBytes(StandardCharsets.UTF_8));
        }
        AudioOfflineCache.PlaybackLease lease = AudioOfflineCache.acquireFile(this, mediaId);
        require(lease != null, "lease acquired");
        AudioOfflineCache.clearCurrent(this, Session.generation(), clear -> {
            try {
                require(clear == AudioOfflineCache.ClearResult.BUSY && accountDir.exists(), "active lease blocks deletion");
                Session.clear(this);
                require(Session.audioCleanupPending(this, Session.audioAccountHash(account)), "retirement persisted");
                Session.save(this, "synthetic-qa-token-again-" + run, account);
                require(AudioOfflineCache.acquireFile(this, mediaId) == null, "old cache blocked after relogin");
                lease.close();
                awaitRetirement(account, accountDir, otherFile, sentinel, System.nanoTime() + 10_000_000_000L);
            } catch (Exception error) { fail(error); }
        });
    }

    private void awaitRetirement(String account, File accountDir, File otherFile, File sentinel, long deadline) {
        if (Session.audioCleanupPending(this, Session.audioAccountHash(account))) {
            if (System.nanoTime() >= deadline) { fail(new IllegalStateException("retirement timeout")); return; }
            new Handler(Looper.getMainLooper()).postDelayed(
                    () -> awaitRetirement(account, accountDir, otherFile, sentinel, deadline), 100);
            return;
        }
        try {
            require(!accountDir.exists() && otherFile.isFile() && sentinel.isFile(), "deferred cleanup isolation");
            require(accountDir.mkdir(), "explicit cleanup fixture");
            File sample = new File(accountDir, "sample.audio");
            write(sample);
            long previous = Session.generation();
            Session.save(this, "synthetic-qa-refreshed-token", account);
            AudioOfflineCache.clearCurrent(this, previous, oldResult -> {
                try {
                    require(oldResult == AudioOfflineCache.ClearResult.SESSION_CHANGED && sample.isFile(),
                            "stale session cannot clean");
                    AudioOfflineCache.clearCurrent(this, Session.generation(), cleared -> {
                        try {
                            require(cleared == AudioOfflineCache.ClearResult.CLEARED && !accountDir.exists(),
                                    "explicit account cleanup");
                            require(otherFile.isFile() && sentinel.isFile(), "other files retained");
                            result.setText("QA_RESULT: PASS\nNo-follow, account isolation, explicit cleanup, active lease and logout/relogin verified on Android.");
                        } catch (Exception error) { fail(error); }
                    });
                } catch (Exception error) { fail(error); }
            });
        } catch (Exception error) { fail(error); }
    }

    private void fail(Exception error) {
        result.setText("QA_RESULT: FAIL\n" + error.getClass().getSimpleName() + ": " + error.getMessage());
    }

    private static void require(boolean condition, String test) {
        if (!condition) throw new IllegalStateException(test);
    }

    private static void write(File file) throws Exception {
        try (FileOutputStream output = new FileOutputStream(file)) { output.write(7); }
    }

    private static String hash(String text) throws Exception {
        byte[] digest = MessageDigest.getInstance("SHA-256").digest(text.getBytes(StandardCharsets.UTF_8));
        StringBuilder result = new StringBuilder();
        for (byte value : digest) result.append(String.format(Locale.ROOT, "%02x", value & 255));
        return result.toString();
    }
}
