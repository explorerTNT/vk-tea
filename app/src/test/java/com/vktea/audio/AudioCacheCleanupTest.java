package com.vktea.audio;

import static org.junit.Assert.*;
import static org.robolectric.Shadows.shadowOf;

import android.content.Context;
import android.os.Looper;
import androidx.media3.common.MediaItem;
import com.vktea.auth.Session;
import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.annotation.Config;
import org.robolectric.annotation.LooperMode;
import org.robolectric.util.ReflectionHelpers;
import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;

@RunWith(RobolectricTestRunner.class)
@Config(sdk = 28)
@LooperMode(LooperMode.Mode.PAUSED)
public class AudioCacheCleanupTest {
    private static final String ACCOUNT = "synthetic-cleanup-account";
    private static final String ID = "vk-audio:41_1";
    private Context context;
    private File accountDir;
    private final AtomicInteger cleaned = new AtomicInteger();
    private AudioOfflineCache.PlaybackLease lease;

    @Before public void setup() throws Exception {
        context = RuntimeEnvironment.getApplication();
        com.vktea.pin.PinGuard.unlock();
        AudioOfflineCache.setAccountCleanerForTests((app, hash) -> {
            if (!hash.equals(Session.audioAccountHash(ACCOUNT))) return false;
            cleaned.incrementAndGet();
            File dir = new File(new File(app.getNoBackupFilesDir(), "offline_audio"), hash);
            File[] files = dir.listFiles();
            if (files != null) for (File f : files) if (!f.delete()) return false;
            return !dir.exists() || dir.delete();
        });
        context.getSharedPreferences("session", Context.MODE_PRIVATE).edit().clear().commit();
        Session.save(context, "synthetic-token", ACCOUNT);
        accountDir = new File(new File(context.getNoBackupFilesDir(), "offline_audio"), Session.audioAccountHash(ACCOUNT));
        assertTrue(accountDir.mkdirs() || accountDir.isDirectory());
        String name = Session.audioAccountHash(ID);
        Files.write(new File(accountDir, name + ".audio").toPath(), new byte[]{1, 2, 3});
        Files.write(new File(accountDir, name + ".json").toPath(), ("{\"id\":\"" + ID + "\"}").getBytes(StandardCharsets.UTF_8));
    }

    @After public void cleanup() throws Exception {
        if (lease != null) lease.close();
        Session.clear(context);
        awaitPending(false);
        AudioOfflineCache.setAccountCleanerForTests(null);
        context.getSharedPreferences("session", Context.MODE_PRIVATE).edit().clear().commit();
    }

    @Test public void playingCacheBlocksClearAndDownload() throws Exception {
        lease = AudioOfflineCache.acquireFile(context, ID);
        assertNotNull(lease);
        AtomicReference<AudioOfflineCache.ClearResult> result = new AtomicReference<>();
        AudioOfflineCache.clearCurrent(context, Session.generation(), result::set);
        shadowOf(Looper.getMainLooper()).idle();
        assertEquals(AudioOfflineCache.ClearResult.BUSY, result.get());
        AtomicReference<Boolean> downloaded = new AtomicReference<>();
        AudioOfflineCache.download(context, new MediaItem.Builder().setMediaId(ID).build(), (success, error) -> downloaded.set(success));
        assertEquals(Boolean.FALSE, downloaded.get());
        assertEquals(0, cleaned.get());
    }

    @Test public void leaseProtectsOnlyItsTrackForIndividualOperations() throws Exception {
        String otherId = "vk-audio:41_2";
        String otherName = Session.audioAccountHash(otherId);
        Files.write(new File(accountDir, otherName + ".audio").toPath(), new byte[]{1, 2, 3});
        Files.write(new File(accountDir, otherName + ".json").toPath(),
                ("{\"id\":\"" + otherId + "\"}").getBytes(StandardCharsets.UTF_8));
        lease = AudioOfflineCache.acquireFile(context, ID);
        assertNotNull(lease);
        AudioOfflineCache.PlaybackLease otherLease = AudioOfflineCache.acquireFile(context, otherId);
        assertNotNull(otherLease);
        otherLease.close();
        AtomicReference<AudioOfflineCache.ClearResult> same = new AtomicReference<>();
        AudioOfflineCache.remove(context, ID, Session.generation(), same::set);
        shadowOf(Looper.getMainLooper()).idle();
        assertEquals(AudioOfflineCache.ClearResult.BUSY, same.get());
        AtomicReference<AudioOfflineCache.ClearResult> different = new AtomicReference<>();
        AudioOfflineCache.remove(context, otherId, Session.generation(), different::set);
        awaitResult(different);
        assertNotEquals(AudioOfflineCache.ClearResult.BUSY, different.get());
        assertTrue(lease.file.isFile());
    }

    @Test public void confirmedClearTargetsOnlyCurrentAccount() throws Exception {
        File other = new File(new File(context.getNoBackupFilesDir(), "offline_audio"), Session.audioAccountHash("another-synthetic-account"));
        assertTrue(other.mkdirs() || other.isDirectory());
        File otherFile = new File(other, "synthetic.audio");
        Files.write(otherFile.toPath(), new byte[]{7});
        try {
            AtomicReference<AudioOfflineCache.ClearResult> result = new AtomicReference<>();
            AudioOfflineCache.clearCurrent(context, Session.generation(), result::set);
            awaitResult(result);
            assertEquals(AudioOfflineCache.ClearResult.CLEARED, result.get());
            assertFalse(accountDir.exists());
            assertTrue(otherFile.exists());
        } finally { otherFile.delete(); other.delete(); }
    }

    @Test public void logoutWaitsForLeaseAndSameAccountCannotUseOldCache() throws Exception {
        lease = AudioOfflineCache.acquireFile(context, ID);
        assertNotNull(lease);
        Session.clear(context);
        assertTrue(Session.audioCleanupPending(context, Session.audioAccountHash(ACCOUNT)));
        Session.save(context, "synthetic-token-again", ACCOUNT);
        assertNull(AudioOfflineCache.findFile(context, ID));
        AtomicReference<AudioOfflineCache.ClearResult> result = new AtomicReference<>();
        AudioOfflineCache.clearCurrent(context, Session.generation(), result::set);
        shadowOf(Looper.getMainLooper()).idle();
        assertEquals(AudioOfflineCache.ClearResult.BUSY, result.get());
        assertTrue(accountDir.exists());
        lease.close(); lease = null;
        awaitPending(false);
        assertFalse(accountDir.exists());
    }

    @Test public void failureNeverClaimsCleanupAndRetryCanRun() throws Exception {
        AudioOfflineCache.setAccountCleanerForTests((app, hash) -> false);
        AtomicReference<AudioOfflineCache.ClearResult> result = new AtomicReference<>();
        AudioOfflineCache.clearCurrent(context, Session.generation(), result::set);
        awaitResult(result);
        assertEquals(AudioOfflineCache.ClearResult.FAILED, result.get());
        assertTrue(accountDir.exists());
        AudioOfflineCache.setAccountCleanerForTests((app, hash) -> {
            File[] files = accountDir.listFiles();
            if (files != null) for (File file : files) if (!file.delete()) return false;
            return !accountDir.exists() || accountDir.delete();
        });
    }

    @Test public void unfinishedWorkerBlocksClear() {
        ReflectionHelpers.setStaticField(AudioOfflineCache.class, "transfers", 1);
        try {
            AtomicReference<AudioOfflineCache.ClearResult> result = new AtomicReference<>();
            AudioOfflineCache.clearCurrent(context, Session.generation(), result::set);
            shadowOf(Looper.getMainLooper()).idle();
            assertEquals(AudioOfflineCache.ClearResult.BUSY, result.get());
        } finally { ReflectionHelpers.setStaticField(AudioOfflineCache.class, "transfers", 0); }
    }

    @Test public void queuedClearDoesNotRunAfterSessionRefresh() throws Exception {
        java.util.concurrent.ExecutorService worker = ReflectionHelpers.getStaticField(AudioOfflineCache.class, "WORKER");
        java.util.concurrent.CountDownLatch started = new java.util.concurrent.CountDownLatch(1);
        java.util.concurrent.CountDownLatch release = new java.util.concurrent.CountDownLatch(1);
        worker.execute(() -> {
            started.countDown();
            try { release.await(5, TimeUnit.SECONDS); }
            catch (InterruptedException interrupted) { Thread.currentThread().interrupt(); }
        });
        assertTrue(started.await(5, TimeUnit.SECONDS));
        try {
            AtomicReference<AudioOfflineCache.ClearResult> result = new AtomicReference<>();
            AudioOfflineCache.clearCurrent(context, Session.generation(), result::set);
            Session.save(context, "synthetic-refreshed-token", ACCOUNT);
            release.countDown();
            awaitResult(result);
            assertEquals(AudioOfflineCache.ClearResult.SESSION_CHANGED, result.get());
            assertEquals(0, cleaned.get());
            assertTrue(accountDir.exists());
        } finally { release.countDown(); }
    }

    @Test public void delayedTransferFreesJobAndSuppressesPreviousSessionCallback() throws Exception {
        java.util.concurrent.ExecutorService worker = ReflectionHelpers.getStaticField(AudioOfflineCache.class, "WORKER");
        java.util.concurrent.CountDownLatch started = new java.util.concurrent.CountDownLatch(1);
        java.util.concurrent.CountDownLatch release = new java.util.concurrent.CountDownLatch(1);
        java.util.concurrent.CountDownLatch finished = new java.util.concurrent.CountDownLatch(1);
        AtomicInteger delivered = new AtomicInteger();
        AtomicReference<Throwable> failure = new AtomicReference<>();
        Class<?> jobClass = Class.forName("com.vktea.audio.AudioOfflineCache$Job");
        java.lang.reflect.Constructor<?> constructor = jobClass.getDeclaredConstructor(android.app.Application.class,
                MediaItem.class, String.class, String.class, long.class, AudioOfflineCache.Callback.class);
        constructor.setAccessible(true);
        Object job = constructor.newInstance(context.getApplicationContext(), new MediaItem.Builder().setMediaId(ID).build(),
                ACCOUNT, "synthetic-token", Session.generation(),
                (AudioOfflineCache.Callback) (success, error) -> delivered.incrementAndGet());
        java.lang.reflect.Method transfer = AudioOfflineCache.class.getDeclaredMethod("transfer", jobClass, String.class);
        transfer.setAccessible(true);
        worker.execute(() -> {
            started.countDown();
            try { release.await(5, TimeUnit.SECONDS); }
            catch (InterruptedException interrupted) { Thread.currentThread().interrupt(); }
        });
        assertTrue(started.await(5, TimeUnit.SECONDS));
        try {
            ReflectionHelpers.setStaticField(AudioOfflineCache.class, "job", job);
            ReflectionHelpers.setStaticField(AudioOfflineCache.class, "transfers", 1);
            worker.execute(() -> {
                try { transfer.invoke(null, job, "not-a-network-url"); }
                catch (Throwable error) { failure.set(error); }
                finally { finished.countDown(); }
            });
            Session.save(context, "synthetic-refreshed-token", ACCOUNT);
            release.countDown();
            assertTrue(finished.await(5, TimeUnit.SECONDS));
            shadowOf(Looper.getMainLooper()).idle();
            assertNull(failure.get());
            assertNull(ReflectionHelpers.getStaticField(AudioOfflineCache.class, "job"));
            assertEquals(0, (int) ReflectionHelpers.getStaticField(AudioOfflineCache.class, "transfers"));
            assertEquals(0, delivered.get());
            assertTrue(accountDir.exists());
        } finally {
            release.countDown();
            assertTrue(finished.await(5, TimeUnit.SECONDS));
            ReflectionHelpers.setStaticField(AudioOfflineCache.class, "job", null);
            ReflectionHelpers.setStaticField(AudioOfflineCache.class, "transfers", 0);
        }
    }

    @Test public void logoutCancelsPendingLookupWithoutCallingPreviousSession() throws Exception {
        AtomicInteger delivered = new AtomicInteger();
        AtomicInteger cancelled = new AtomicInteger();
        Class<?> jobClass = Class.forName("com.vktea.audio.AudioOfflineCache$Job");
        java.lang.reflect.Constructor<?> constructor = jobClass.getDeclaredConstructor(android.app.Application.class,
                MediaItem.class, String.class, String.class, long.class, AudioOfflineCache.Callback.class);
        constructor.setAccessible(true);
        Object job = constructor.newInstance(context.getApplicationContext(), new MediaItem.Builder().setMediaId(ID).build(),
                ACCOUNT, "synthetic-token", Session.generation(),
                (AudioOfflineCache.Callback) (success, error) -> delivered.incrementAndGet());
        java.lang.reflect.Field request = jobClass.getDeclaredField("request");
        request.setAccessible(true);
        request.set(job, new com.vktea.audio.catalog.VkAudioRepository.Request() {
            @Override public void cancel() { cancelled.incrementAndGet(); }
            @Override public boolean isCanceled() { return cancelled.get() != 0; }
        });
        ReflectionHelpers.setStaticField(AudioOfflineCache.class, "job", job);
        try {
            Session.clear(context);
            shadowOf(Looper.getMainLooper()).idle();
            assertEquals(1, cancelled.get());
            assertEquals(0, delivered.get());
            assertNull(ReflectionHelpers.getStaticField(AudioOfflineCache.class, "job"));
            awaitPending(false);
            Session.save(context, "synthetic-token-again", ACCOUNT);
        } finally { ReflectionHelpers.setStaticField(AudioOfflineCache.class, "job", null); }
    }

    private void awaitPending(boolean pending) throws Exception {
        long until = System.nanoTime() + TimeUnit.SECONDS.toNanos(5);
        while (Session.audioCleanupPending(context, Session.audioAccountHash(ACCOUNT)) != pending && System.nanoTime() < until) Thread.sleep(10);
        assertEquals(pending, Session.audioCleanupPending(context, Session.audioAccountHash(ACCOUNT)));
    }
    private static void awaitResult(AtomicReference<?> result) throws Exception {
        long until = System.nanoTime() + TimeUnit.SECONDS.toNanos(5);
        while (result.get() == null && System.nanoTime() < until) { shadowOf(Looper.getMainLooper()).idle(); Thread.sleep(10); }
        shadowOf(Looper.getMainLooper()).idle();
        assertNotNull(result.get());
    }
}
