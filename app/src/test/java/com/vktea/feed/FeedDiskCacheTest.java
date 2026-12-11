package com.vktea.feed;

import static org.junit.Assert.*;

import android.content.Context;

import com.vktea.auth.Session;
import com.vktea.pin.PinGuard;

import org.json.JSONObject;
import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.annotation.Config;

import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;

import javax.crypto.SecretKey;
import javax.crypto.spec.SecretKeySpec;

/** Synthetic responses and an in-memory key; no VK account or requests are used. */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 28)
public class FeedDiskCacheTest {
    private Context context;
    private FeedDiskCache cache;
    private long generation, epoch;
    private static final long NOW = 1700000000000L;
    private final SecretKey key = new SecretKeySpec(new byte[32], "AES");

    @Before public void setUp() {
        context = RuntimeEnvironment.getApplication();
        Session.clear(context);
        Session.save(context, "test-token", "42");
        generation = Session.generation();
        epoch = PinGuard.operationEpoch();
        cache = new FeedDiskCache(context, () -> key);
    }

    @After public void tearDown() { Session.clear(context); }

    @Test public void encryptedAndBoundToAccountListAndSort() throws Exception {
        JSONObject feed = feed("private synthetic feed");
        cache.write("42", generation, epoch, 1, false, feed, NOW);
        File original = FeedDiskCache.file(context, "42", 1, false);
        byte[] ciphertext = Files.readAllBytes(original.toPath());
        assertFalse(new String(ciphertext, StandardCharsets.UTF_8).contains("private synthetic feed"));
        assertEquals(context.getNoBackupFilesDir(), original.getParentFile());
        assertNotNull(cache.read("42", generation, epoch, 1, false, NOW));
        assertNull(cache.read("42", generation, epoch, 2, false, NOW));
        assertNull(cache.read("42", generation, epoch, 1, true, NOW));
        assertNull(cache.read("84", generation, epoch, 1, false, NOW));

        // Moving ciphertext to another context must not make it authentic there.
        File other = FeedDiskCache.file(context, "42", 2, false);
        Files.write(other.toPath(), ciphertext);
        assertNull(cache.read("42", generation, epoch, 2, false, NOW));
        Session.save(context, "test-token-b", "84");
        assertNull(cache.read("42", generation, epoch, 1, false, NOW));
    }

    @Test public void integrityExpiryAndSizeFailuresAreClosed() throws Exception {
        cache.write("42", generation, epoch, 0, false, feed("one"), NOW);
        File file = FeedDiskCache.file(context, "42", 0, false);
        assertNull(cache.read("42", generation, epoch, 0, false, NOW + FeedDiskCache.TTL_MS + 1));
        assertNull(cache.read("42", generation, epoch, 0, false, NOW - 1));
        byte[] data = Files.readAllBytes(file.toPath());
        data[data.length - 1] ^= 1;
        Files.write(file.toPath(), data);
        assertNull(cache.read("42", generation, epoch, 0, false, NOW));
        Files.write(file.toPath(), new byte[FeedDiskCache.MAX_BYTES + 1]);
        assertNull(cache.read("42", generation, epoch, 0, false, NOW));
    }

    @Test public void oldSessionAndWrongPinEpochCannotPublish() throws Exception {
        File target = FeedDiskCache.file(context, "42", 3, false);
        Files.deleteIfExists(target.toPath());
        cache.write("42", generation, epoch + 1, 3, false, feed("locked"), NOW);
        assertFalse(target.exists());
        Session.clear(context);
        cache.write("42", generation, epoch, 3, false, feed("old session"), NOW);
        assertFalse(target.exists());
    }

    @Test public void cleanupOnlyTouchesKnownLegacyFeedFiles() throws Exception {
        File plain = new File(context.getFilesDir(), "feed_cache.json");
        File scoped = new File(context.getFilesDir(), "feed_cache_" + repeat('a', 64) + ".json");
        File unrelated = new File(context.getFilesDir(), "feed_cache_keep.json");
        Files.write(plain.toPath(), new byte[]{1});
        Files.write(scoped.toPath(), new byte[]{1});
        Files.write(unrelated.toPath(), new byte[]{1});
        try {
            FeedDiskCache.removeLegacy(context);
            assertFalse(plain.exists());
            assertFalse(scoped.exists());
            assertTrue(unrelated.exists());
        } finally { Files.deleteIfExists(unrelated.toPath()); }
    }

    @Test public void expiredCleanupLeavesOtherFilesAlone() throws Exception {
        File old = FeedDiskCache.file(context, "42", 7, false);
        File fresh = FeedDiskCache.file(context, "42", 8, false);
        File unrelated = new File(context.getNoBackupFilesDir(), "feed-v1-keep.bin");
        Files.write(old.toPath(), new byte[]{1});
        Files.write(fresh.toPath(), new byte[]{1});
        Files.write(unrelated.toPath(), new byte[]{1});
        long now = System.currentTimeMillis();
        assertTrue(old.setLastModified(now - FeedDiskCache.TTL_MS - 10000));
        try {
            FeedDiskCache.removeExpired(context, now);
            assertFalse(old.exists());
            assertTrue(fresh.exists());
            assertTrue(unrelated.exists());
        } finally {
            Files.deleteIfExists(fresh.toPath());
            Files.deleteIfExists(unrelated.toPath());
        }
    }

    private static String repeat(char c, int count) {
        char[] chars = new char[count];
        java.util.Arrays.fill(chars, c);
        return new String(chars);
    }
    private static JSONObject feed(String text) throws Exception {
        return new JSONObject().put("response", new JSONObject().put("items",
                new org.json.JSONArray().put(new JSONObject().put("text", text))));
    }
}
