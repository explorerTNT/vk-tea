package com.vktea.groups;

import static org.junit.Assert.*;
import android.content.Context;
import android.content.ContextWrapper;
import com.vktea.auth.Session;
import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.Collections;
import java.util.concurrent.TimeUnit;
import javax.crypto.spec.SecretKeySpec;
import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.annotation.Config;

@RunWith(RobolectricTestRunner.class)
@Config(sdk = 28)
public class GroupsDiskCacheTest {
    private Context context;
    private GroupsDiskCache cache;
    private long generation, now;
    private File file;
    private final SecretKeySpec key = new SecretKeySpec(new byte[32], "AES");
    private static void waitCleanup() throws Exception {
        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(5);
        while (GroupsDiskCache.cleanupPending() && System.nanoTime() < deadline) Thread.sleep(5);
        assertFalse(GroupsDiskCache.cleanupPending());
    }
    @Before public void setup() throws Exception {
        context = RuntimeEnvironment.getApplication();
        context.getSharedPreferences("session", Context.MODE_PRIVATE).edit().clear().commit();
        GroupsDiskCache.clear(context); waitCleanup();
        Session.save(context, "synthetic-token", "101"); waitCleanup();
        generation = Session.generation(); now = System.currentTimeMillis();
        cache = new GroupsDiskCache(context, () -> key);
        file = new File(context.getNoBackupFilesDir(), "groups-v1.bin");
    }
    @After public void cleanup() throws Exception {
        GroupsDiskCache.clear(context); waitCleanup();
        context.getSharedPreferences("session", Context.MODE_PRIVATE).edit().clear().commit();
    }
    private Group group() { return new Group(42, "Synthetic Group", "https://synthetic.invalid/private", "handle", "private activity", "group", 1, true, 3, 500, true); }
    @Test public void encryptedCacheStoresOnlyIdAndName() throws Exception {
        cache.write("101", generation, Collections.singletonList(group()), now);
        byte[] raw = Files.readAllBytes(file.toPath());
        String text = new String(raw, StandardCharsets.ISO_8859_1);
        assertFalse(text.contains("Synthetic Group")); assertFalse(text.contains("synthetic-token"));
        assertFalse(text.contains("private activity"));
        GroupsSnapshotStore.Snapshot saved = cache.read("101", generation, now);
        assertNotNull(saved); assertEquals(now, saved.savedAt); assertEquals(1, saved.groups.size());
        Group restored = saved.groups.get(0);
        assertEquals(42, restored.id); assertEquals("Synthetic Group", restored.name);
        assertEquals("", restored.photo); assertEquals("", restored.activity); assertEquals("", restored.screenName);
        assertEquals(-1, restored.membersCount); assertFalse(restored.isManaged()); assertFalse(restored.verified);
    }
    @Test public void expiryTamperAndWrongKeyAreRejected() throws Exception {
        cache.write("101", generation, Collections.singletonList(group()), now);
        assertNull(cache.read("101", generation, now - 1));
        assertNull(cache.read("101", generation, now + GroupsDiskCache.TTL_MS + 1));
        GroupsDiskCache other = new GroupsDiskCache(context, () -> new SecretKeySpec(new byte[16], "AES"));
        assertNull(other.read("101", generation, now));
        byte[] bytes = Files.readAllBytes(file.toPath()); bytes[bytes.length - 1] ^= 1;
        Files.write(file.toPath(), bytes); assertNull(cache.read("101", generation, now));
    }
    @Test public void accountSwitchLogoutAndLateWriteAreBlocked() throws Exception {
        cache.write("101", generation, Collections.singletonList(group()), now);
        byte[] old = Files.readAllBytes(file.toPath());
        GroupsDiskCache.WriteTicket ticket = cache.reserveWrite("101", generation);
        Session.save(context, "second-synthetic-token", "202"); waitCleanup();
        assertFalse(file.exists());
        Files.write(file.toPath(), old);
        assertNull(cache.read("202", Session.generation(), now));
        GroupsDiskCache.clear(context); waitCleanup();
        cache.write("101", generation, Collections.singletonList(group()), now, ticket);
        assertFalse(file.exists());
        cache.write("202", Session.generation(), Collections.singletonList(group()), now);
        Session.clear(context); waitCleanup(); assertFalse(file.exists());
    }
    @Test public void invalidationAndNewerWriteRejectOlderTickets() throws Exception {
        GroupsDiskCache.WriteTicket old = cache.reserveWrite("101", generation);
        GroupsDiskCache.WriteTicket fresh = cache.reserveWrite("101", generation);
        Group newer = new Group(99, "New", "", "", "", "", 0, false, 0, -1, false);
        cache.write("101", generation, Collections.singletonList(newer), now, fresh);
        cache.write("101", generation, Collections.singletonList(group()), now, old);
        assertEquals(99, cache.read("101", generation, now).groups.get(0).id);
        GroupsDiskCache.clear(context); waitCleanup();
        cache.write("101", generation, Collections.singletonList(group()), now, fresh);
        assertFalse(file.exists());
    }
    @Test public void failedDeletionAndKeyRevocationFailClosed() throws Exception {
        cache.write("101", generation, Collections.singletonList(group()), now);
        ContextWrapper broken = new ContextWrapper(context) {
            @Override public Context getApplicationContext() { return this; }
            @Override public File getNoBackupFilesDir() { throw new IllegalStateException("synthetic error"); }
        };
        GroupsDiskCache.clear(broken, () -> { throw new IllegalStateException("synthetic error"); });
        waitCleanup();
        assertNull(cache.read("101", generation, now)); assertNull(cache.reserveWrite("101", generation));
        GroupsDiskCache.clear(context, () -> { throw new IllegalStateException("synthetic error"); });
        waitCleanup(); cache.write("101", generation, Collections.singletonList(group()), now);
        assertNotNull(cache.read("101", generation, now));
    }
}
