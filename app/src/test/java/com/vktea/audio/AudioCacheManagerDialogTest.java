package com.vktea.audio;

import static org.junit.Assert.*;
import static org.robolectric.Shadows.shadowOf;

import android.os.Bundle;
import android.os.Looper;
import android.widget.TextView;

import androidx.appcompat.app.AlertDialog;
import androidx.appcompat.app.AppCompatActivity;

import com.vktea.R;
import com.vktea.auth.Session;

import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.Robolectric;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.android.controller.ActivityController;
import org.robolectric.annotation.Config;
import org.robolectric.annotation.LooperMode;
import org.robolectric.shadows.ShadowDialog;

import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.security.MessageDigest;
import java.util.Locale;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

@RunWith(RobolectricTestRunner.class)
@Config(sdk = 28)
@LooperMode(LooperMode.Mode.PAUSED)
public class AudioCacheManagerDialogTest {
    @Test public void dialogShowsReadOnlyUsageAndRefreshDoesNotDelete() throws Exception {
        ActivityController<Host> host = Robolectric.buildActivity(Host.class).setup();
        Host activity = host.get();
        Session.save(activity, "synthetic-token", "41");
        File dir = new File(new File(activity.getNoBackupFilesDir(), "offline_audio"), hash("41"));
        assertTrue(dir.mkdirs() || dir.isDirectory());
        String prefix = hash("vk-audio:41_1");
        File audio = new File(dir, prefix + ".audio"); Files.write(audio.toPath(), new byte[]{1, 2, 3});
        Files.write(new File(dir, prefix + ".json").toPath(),
                "{\"id\":\"vk-audio:41_1\"}".getBytes(StandardCharsets.UTF_8));
        try {
            AudioCacheManagerDialog.show(activity);
            AlertDialog info = (AlertDialog) ShadowDialog.getLatestDialog();
            await(() -> info.getButton(AlertDialog.BUTTON_POSITIVE).isEnabled());
            TextView message = info.findViewById(android.R.id.message);
            assertNotNull(message); assertTrue(message.getText().toString().contains("1"));
            assertEquals(activity.getString(R.string.audio_storage_usage, 1,
                            android.text.format.Formatter.formatFileSize(activity, 3)),
                    message.getText().toString());
            assertEquals(activity.getString(R.string.audio_storage_refresh),
                    info.getButton(AlertDialog.BUTTON_POSITIVE).getText().toString());
            info.getButton(AlertDialog.BUTTON_POSITIVE).performClick();
            await(() -> info.getButton(AlertDialog.BUTTON_POSITIVE).isEnabled());
            assertTrue(audio.isFile());
        } finally {
            AudioOfflineCache.clearAll(activity);
            activity.getSharedPreferences("session", 0).edit().clear().commit();
            host.close();
        }
    }

    @Test public void delayedScanCanFinishAfterDialogAndActivityClose() throws Exception {
        ActivityController<Host> host = Robolectric.buildActivity(Host.class).setup();
        Host activity = host.get();
        Session.save(activity, "synthetic-token", "41");
        java.lang.reflect.Field field = AudioCacheStorageStats.class.getDeclaredField("WORKER");
        field.setAccessible(true);
        java.util.concurrent.ExecutorService worker = (java.util.concurrent.ExecutorService) field.get(null);
        java.util.concurrent.CountDownLatch started = new java.util.concurrent.CountDownLatch(1);
        java.util.concurrent.CountDownLatch release = new java.util.concurrent.CountDownLatch(1);
        java.util.concurrent.CountDownLatch finished = new java.util.concurrent.CountDownLatch(1);
        AlertDialog info = null;
        boolean hostClosed = false;
        worker.execute(() -> {
            started.countDown();
            try { release.await(5, TimeUnit.SECONDS); }
            catch (InterruptedException e) { Thread.currentThread().interrupt(); }
        });
        try {
            assertTrue(started.await(5, TimeUnit.SECONDS));
            AudioCacheManagerDialog.show(activity);
            info = (AlertDialog) ShadowDialog.getLatestDialog();
            // AlertDialog installs its OnShow listener through the paused main looper.
            shadowOf(Looper.getMainLooper()).idle();
            assertFalse(info.getButton(AlertDialog.BUTTON_POSITIVE).isEnabled());
            info.dismiss();
            host.close();
            hostClosed = true;
            worker.execute(finished::countDown);
            release.countDown();
            assertTrue(finished.await(5, TimeUnit.SECONDS));
            shadowOf(Looper.getMainLooper()).idle();
            assertFalse(info.isShowing());
        } finally {
            release.countDown();
            if (info != null && info.isShowing()) info.dismiss();
            if (!hostClosed) host.close();
            activity.getSharedPreferences("session", 0).edit().clear().commit();
        }
    }

    @Test public void cleanupRequiresConfirmationAndReportsBusyWithoutClaimingSuccess() throws Exception {
        ActivityController<Host> host = Robolectric.buildActivity(Host.class).setup();
        Host activity = host.get();
        Session.save(activity, "synthetic-token", "41");
        AtomicInteger calls = new AtomicInteger();
        try {
            AudioCacheManagerDialog.show(activity, (context, generation, callback) -> {
                calls.incrementAndGet();
                assertEquals(Session.generation(), generation);
                callback.onComplete(AudioOfflineCache.ClearResult.BUSY);
            });
            AlertDialog info = (AlertDialog) ShadowDialog.getLatestDialog();
            await(() -> info.getButton(AlertDialog.BUTTON_NEUTRAL).isEnabled());
            info.getButton(AlertDialog.BUTTON_NEUTRAL).performClick();
            shadowOf(Looper.getMainLooper()).idle();
            AlertDialog confirm = (AlertDialog) ShadowDialog.getLatestDialog();
            assertNotSame(info, confirm);
            assertEquals(0, calls.get());
            confirm.getButton(AlertDialog.BUTTON_POSITIVE).performClick();
            shadowOf(Looper.getMainLooper()).idle();
            assertEquals(1, calls.get());
            assertEquals(activity.getString(R.string.audio_storage_busy),
                    ((TextView) info.findViewById(android.R.id.message)).getText().toString());
            assertTrue(info.getButton(AlertDialog.BUTTON_NEUTRAL).isEnabled());
        } finally {
            activity.getSharedPreferences("session", 0).edit().clear().commit();
            host.close();
        }
    }

    @Test public void sessionChangeDismissesConfirmationWithoutCleaningOtherAccount() throws Exception {
        ActivityController<Host> host = Robolectric.buildActivity(Host.class).setup();
        Host activity = host.get();
        Session.save(activity, "synthetic-token", "41");
        AtomicInteger calls = new AtomicInteger();
        try {
            AudioCacheManagerDialog.show(activity, (context, generation, callback) -> calls.incrementAndGet());
            AlertDialog info = (AlertDialog) ShadowDialog.getLatestDialog();
            await(() -> info.getButton(AlertDialog.BUTTON_NEUTRAL).isEnabled());
            info.getButton(AlertDialog.BUTTON_NEUTRAL).performClick();
            shadowOf(Looper.getMainLooper()).idle();
            AlertDialog confirm = (AlertDialog) ShadowDialog.getLatestDialog();
            Session.save(activity, "new-synthetic-token", "42");
            shadowOf(Looper.getMainLooper()).idle();
            assertFalse(info.isShowing());
            assertFalse(confirm.isShowing());
            assertEquals(0, calls.get());
        } finally {
            activity.getSharedPreferences("session", 0).edit().clear().commit();
            host.close();
        }
    }

    private interface Check { boolean done(); }
    private static void await(Check condition) throws Exception {
        // OnShow is queued in PAUSED mode: initialise the actual loading state
        // before testing the button, whose platform default is enabled.
        shadowOf(Looper.getMainLooper()).idle();
        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(5);
        while (!condition.done() && System.nanoTime() < deadline) {
            shadowOf(Looper.getMainLooper()).idle();
            Thread.sleep(5);
        }
        shadowOf(Looper.getMainLooper()).idle();
        assertTrue("Timed out waiting for cache inspection", condition.done());
    }

    private static String hash(String value) throws Exception {
        byte[] raw = MessageDigest.getInstance("SHA-256").digest(value.getBytes(StandardCharsets.UTF_8));
        StringBuilder out = new StringBuilder();
        for (byte b : raw) out.append(String.format(Locale.ROOT, "%02x", b & 255));
        return out.toString();
    }

    public static class Host extends AppCompatActivity {
        @Override protected void onCreate(Bundle state) { setTheme(R.style.Theme_VKTea); super.onCreate(state); }
    }
}
