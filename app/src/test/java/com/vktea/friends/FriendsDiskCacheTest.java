package com.vktea.friends;

import static org.junit.Assert.*;
import android.content.Context;
import com.vktea.auth.Session;
import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.Collections;
import javax.crypto.spec.SecretKeySpec;
import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.annotation.Config;

/** Encryption is tested with an in-memory key; real Android Keystore requires device testing. */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 28)
public class FriendsDiskCacheTest {
    private Context context;
    private FriendsDiskCache cache;
    private long generation, now;
    private File file;
    private final SecretKeySpec key = new SecretKeySpec(new byte[32], "AES");
    @Before public void setup() throws Exception {
        context = RuntimeEnvironment.getApplication();
        context.getSharedPreferences("session", Context.MODE_PRIVATE).edit().clear().commit();
        FriendsDiskCache.clear(context);
        awaitCleanup();
        Session.save(context, "synthetic-token-do-not-store", "101");
        generation = Session.generation(); now = System.currentTimeMillis();
        cache = new FriendsDiskCache(context, () -> key);
        file = new File(context.getNoBackupFilesDir(), "friends-v1.bin");
    }
    @After public void cleanup() throws Exception {
        FriendsDiskCache.clear(context);
        awaitCleanup();
        context.getSharedPreferences("session", Context.MODE_PRIVATE).edit().clear().commit();
    }
    private Friend friend() {
        return new Friend(42, "SyntheticFirstName", "SyntheticLastName", "https://synthetic.invalid/private-url",
                true, true, 123, 1, "synthetic-private-status", "29.2.2000");
    }
    private static void awaitCleanup() throws Exception {
        long deadline = System.nanoTime() + java.util.concurrent.TimeUnit.SECONDS.toNanos(5);
        while (FriendsDiskCache.cleanupPending() && System.nanoTime() < deadline) Thread.sleep(5);
        assertFalse("cache cleanup did not finish", FriendsDiskCache.cleanupPending());
    }
    @Test public void encryptedSnapshotContainsOnlyIdentityAndRestoresWithoutPresence() throws Exception {
        cache.write("101", generation, Collections.singletonList(friend()), now);
        byte[] bytes = Files.readAllBytes(file.toPath());
        String raw = new String(bytes, StandardCharsets.ISO_8859_1);
        assertFalse(raw.contains("SyntheticFirstName"));
        assertFalse(raw.contains("synthetic-token-do-not-store"));
        assertFalse(raw.contains("private-url")); assertFalse(raw.contains("synthetic-private-status"));
        FriendsSnapshotStore.Snapshot snapshot = cache.read("101", generation, now);
        assertNotNull(snapshot); assertEquals(now, snapshot.savedAt); assertEquals(1, snapshot.friends.size());
        Friend copy = snapshot.friends.get(0);
        assertEquals(42, copy.id); assertEquals("SyntheticFirstName", copy.firstName);
        assertEquals("SyntheticLastName", copy.lastName); assertEquals("", copy.photo);
        assertEquals("", copy.status); assertEquals("", copy.birthDate); assertFalse(copy.online); assertEquals(0, copy.lastSeen);
    }
    @Test public void tamperWrongKeyExpiryAndClockRollbackFailClosed() throws Exception {
        cache.write("101", generation, Collections.singletonList(friend()), now);
        FriendsDiskCache restarted = new FriendsDiskCache(context, () -> key);
        assertNotNull(restarted.read("101", generation, now));
        assertNull(restarted.read("101", generation, now + FriendsDiskCache.TTL_MS + 1));
        assertNull(cache.read("101", generation, now - 1));
        FriendsDiskCache otherKey = new FriendsDiskCache(context, () -> new SecretKeySpec(new byte[]{1,0,0,0,0,0,0,0,0,0,0,0,0,0,0,0}, "AES"));
        assertNull(otherKey.read("101", generation, now));
        byte[] bytes = Files.readAllBytes(file.toPath()); bytes[bytes.length - 1] ^= 1;
        Files.write(file.toPath(), bytes);
        assertNull(cache.read("101", generation, now));
    }
    @Test public void accountBoundCiphertextAndLogoutRejectLateWrites() throws Exception {
        cache.write("101", generation, Collections.singletonList(friend()), now);
        byte[] old = Files.readAllBytes(file.toPath());
        Session.save(context, "other-synthetic-token", "202");
        awaitCleanup();
        assertFalse(file.exists());
        Files.write(file.toPath(), old); // Simulate copied old-account data without any real user data.
        assertNull(cache.read("202", Session.generation(), now));
        FriendsDiskCache.clear(context);
        awaitCleanup();
        cache.write("101", generation, Collections.singletonList(friend()), now);
        assertFalse(file.exists());
        cache.write("202", Session.generation(), Collections.singletonList(friend()), now);
        assertTrue(file.exists());
        Session.clear(context);
        awaitCleanup();
        assertFalse(file.exists());
    }
    @Test public void unavailableKeyDoesNotCreatePlaintextFallback() {
        FriendsDiskCache unavailable = new FriendsDiskCache(context, () -> { throw new IllegalStateException("unavailable"); });
        unavailable.write("101", generation, Collections.singletonList(friend()), now);
        assertFalse(file.exists());
        assertNull(unavailable.read("101", generation, now));
    }
    @Test public void invalidationBlocksAnOlderQueuedWriteEvenInTheSameSession() throws Exception {
        long oldRevision = FriendsDiskCache.revision();
        FriendsDiskCache.clear(context);
        awaitCleanup();
        cache.write("101", generation, Collections.singletonList(friend()), now, oldRevision);
        assertFalse(file.exists());
        cache.write("101", generation, Collections.singletonList(friend()), now);
        assertNotNull(cache.read("101", generation, now));
    }
    @Test public void keyRevocationFailureDoesNotPreventFileDeletionOrCrashLogout() throws Exception {
        cache.write("101", generation, Collections.singletonList(friend()), now);
        assertTrue(file.exists());
        long revision = FriendsDiskCache.revision();
        FriendsDiskCache.clear(context, () -> { throw new IllegalStateException("unavailable"); });
        awaitCleanup();
        assertFalse(file.exists()); assertTrue(FriendsDiskCache.revision() > revision);
    }
    @Test public void slowRevocationDoesNotBlockSessionAndCacheFailsClosed() throws Exception {
        cache.write("101", generation, Collections.singletonList(friend()), now);
        assertTrue(file.exists());
        java.util.concurrent.CountDownLatch entered = new java.util.concurrent.CountDownLatch(1);
        java.util.concurrent.CountDownLatch resume = new java.util.concurrent.CountDownLatch(1);
        FriendsDiskCache.clear(context, () -> {
            entered.countDown();
            if (!resume.await(4, java.util.concurrent.TimeUnit.SECONDS)) throw new IllegalStateException("timeout");
        });
        assertTrue(entered.await(2, java.util.concurrent.TimeUnit.SECONDS));
        try {
            assertTrue(FriendsDiskCache.cleanupPending());
            assertNull(cache.read("101", generation, now));
            assertNull(cache.reserveWrite("101", generation));
            // The worker holds the IO lock; switching credentials on the caller thread must still finish.
            java.util.concurrent.CountDownLatch saved = new java.util.concurrent.CountDownLatch(1);
            Thread switcher = new Thread(() -> { Session.save(context, "refreshed-token", "101"); saved.countDown(); });
            switcher.start();
            assertTrue("session change blocked by cache IO", saved.await(2, java.util.concurrent.TimeUnit.SECONDS));
            switcher.join(2000);
        } finally {
            resume.countDown();
            awaitCleanup();
        }
        assertFalse(file.exists());
    }
    @Test public void failedDeletionAndRevocationKeepCacheClosedUntilLaterSuccessfulCleanup() throws Exception {
        cache.write("101", generation, Collections.singletonList(friend()), now);
        android.content.ContextWrapper broken = new android.content.ContextWrapper(context) {
            @Override public Context getApplicationContext() { return this; }
            @Override public File getNoBackupFilesDir() { throw new IllegalStateException("storage unavailable"); }
        };
        FriendsDiskCache.clear(broken, () -> { throw new IllegalStateException("keystore unavailable"); });
        awaitCleanup();
        assertNull(cache.read("101", generation, now));
        assertNull(cache.reserveWrite("101", generation));
        assertTrue(file.exists());
        FriendsDiskCache.clear(context, () -> { throw new IllegalStateException("keystore unavailable"); });
        awaitCleanup();
        cache.write("101", generation, Collections.singletonList(friend()), now);
        assertNotNull(cache.read("101", generation, now));
    }
    @Test public void accountSwitchDuringEncryptionRejectsLateWrite() throws Exception {
        java.util.concurrent.CountDownLatch entered = new java.util.concurrent.CountDownLatch(1);
        java.util.concurrent.CountDownLatch resume = new java.util.concurrent.CountDownLatch(1);
        FriendsDiskCache slow = new FriendsDiskCache(context, () -> {
            entered.countDown();
            if (!resume.await(3, java.util.concurrent.TimeUnit.SECONDS)) throw new IllegalStateException("timeout");
            return key;
        });
        Thread writer = new Thread(() -> slow.write("101", generation, Collections.singletonList(friend()), now));
        writer.start();
        assertTrue(entered.await(3, java.util.concurrent.TimeUnit.SECONDS));
        Session.save(context, "other-synthetic-token", "202");
        resume.countDown();
        writer.join(3000);
        awaitCleanup();
        assertFalse(writer.isAlive());
        assertFalse(file.exists());
    }
    @Test public void oversizedNameIsNotPersisted() {
        Friend oversized = new Friend(1, new String(new char[513]).replace('\0', 'x'), "", "", false, false, 0, 0, "");
        cache.write("101", generation, Collections.singletonList(oversized), now);
        assertFalse(file.exists());
    }
    @Test public void slowerOlderWriterCannotReplaceNewerSnapshot() throws Exception {
        java.util.concurrent.CountDownLatch entered = new java.util.concurrent.CountDownLatch(1);
        java.util.concurrent.CountDownLatch resume = new java.util.concurrent.CountDownLatch(1);
        FriendsDiskCache slow = new FriendsDiskCache(context, () -> {
            entered.countDown();
            if (!resume.await(3, java.util.concurrent.TimeUnit.SECONDS)) throw new IllegalStateException("timeout");
            return key;
        });
        Thread older = new Thread(() -> slow.write("101", generation, Collections.singletonList(friend()), now));
        older.start(); assertTrue(entered.await(3, java.util.concurrent.TimeUnit.SECONDS));
        Friend fresh = new Friend(99, "Fresh", "", "", false, false, 0, 0, "");
        cache.write("101", generation, Collections.singletonList(fresh), now + 1);
        resume.countDown(); older.join(3000);
        assertFalse(older.isAlive());
        FriendsSnapshotStore.Snapshot saved = cache.read("101", generation, now + 1);
        assertNotNull(saved); assertEquals(99, saved.friends.get(0).id);
    }
    @Test public void olderRequestCompletingAfterNewerRequestCannotReplaceSnapshot() {
        FriendsDiskCache.WriteTicket oldRequest = cache.reserveWrite("101", generation);
        FriendsDiskCache.WriteTicket newRequest = cache.reserveWrite("101", generation);
        Friend fresh = new Friend(99, "Fresh", "", "", false, false, 0, 0, "");
        cache.write("101", generation, Collections.singletonList(fresh), now + 1, newRequest);
        cache.write("101", generation, Collections.singletonList(friend()), now + 2, oldRequest);
        FriendsSnapshotStore.Snapshot saved = cache.read("101", generation, now + 2);
        assertNotNull(saved); assertEquals(99, saved.friends.get(0).id);
    }
}
