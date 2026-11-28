package com.vktea.audio;

import static org.junit.Assert.*;

import android.content.Context;

import com.vktea.auth.Session;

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
import java.security.MessageDigest;
import java.util.Locale;

@RunWith(RobolectricTestRunner.class)
@Config(sdk = 28)
public class AudioCacheStorageStatsTest {
    private Context context;
    private File own, other;

    @Before public void setUp() throws Exception {
        context = RuntimeEnvironment.getApplication();
        context.getSharedPreferences("session", Context.MODE_PRIVATE).edit().clear().commit();
        Session.save(context, "synthetic-token", "41");
        own = dir("41"); other = dir("42");
        assertTrue(own.mkdirs() || own.isDirectory());
        assertTrue(other.mkdirs() || other.isDirectory());
    }

    @After public void tearDown() { AudioOfflineCache.clearAll(context); }

    @Test public void readsOnlyCurrentAccountAndCountsBytesForMalformedMetadata() throws Exception {
        String good = "vk-audio:41_1", invalid = "vk-audio:41_2", mismatched = "vk-audio:41_3";
        File audio = saved(own, good, 3); saved(own, invalid, 5); saved(own, mismatched, 7);
        File otherAudio = saved(other, "vk-audio:42_1", 9);
        Files.write(new File(own, hash(invalid) + ".json").toPath(), "{}".getBytes(StandardCharsets.UTF_8));
        Files.write(new File(own, hash(mismatched) + ".json").toPath(),
                ("{\"id\":\"" + good + "\"}").getBytes(StandardCharsets.UTF_8));
        AudioCacheStorageStats.Result result = AudioCacheStorageStats.inspect(context, Session.snapshot(context));
        assertEquals(1, result.tracks); assertEquals(15, result.bytes);
        assertFalse(result.sessionChanged); assertTrue(audio.isFile()); assertTrue(otherAudio.isFile());
    }

    @Test public void staleSessionDoesNotReturnPreviousAccountCounts() throws Exception {
        saved(own, "vk-audio:41_4", 8);
        Session.Snapshot old = Session.snapshot(context);
        Session.save(context, "new-synthetic-token", "41");
        AudioCacheStorageStats.Result result = AudioCacheStorageStats.inspect(context, old);
        assertTrue(result.sessionChanged); assertEquals(0, result.tracks); assertEquals(0, result.bytes);
    }

    @Test public void doesNotFollowSymlinkedHlsEntry() throws Exception {
        String id = "vk-audio:41_6", prefix = hash(id);
        File outside = new File(context.getCacheDir(), "synthetic-outside");
        assertTrue(outside.mkdirs() || outside.isDirectory());
        File protectedFile = new File(outside, "protected"); Files.write(protectedFile.toPath(), new byte[]{7});
        File hls = new File(own, prefix + ".hls"); assertTrue(hls.mkdir());
        Files.write(new File(own, prefix + ".json").toPath(), ("{\"id\":\"" + id + "\"}").getBytes(StandardCharsets.UTF_8));
        File link = new File(hls, "nested");
        try { Files.createSymbolicLink(link.toPath(), outside.toPath()); }
        catch (UnsupportedOperationException | java.io.IOException | SecurityException unavailable) {
            org.junit.Assume.assumeNoException(unavailable);
        }
        try {
            AudioCacheStorageStats.Result result = AudioCacheStorageStats.inspect(context, Session.snapshot(context));
            assertTrue(result.incomplete); assertTrue(protectedFile.isFile());
        } finally { Files.deleteIfExists(link.toPath()); }
    }

    private File dir(String account) throws Exception {
        return new File(new File(context.getNoBackupFilesDir(), "offline_audio"), hash(account));
    }
    private static File saved(File dir, String id, int bytes) throws Exception {
        String name = hash(id);
        File audio = new File(dir, name + ".audio"); Files.write(audio.toPath(), new byte[bytes]);
        Files.write(new File(dir, name + ".json").toPath(), ("{\"id\":\"" + id + "\"}").getBytes(StandardCharsets.UTF_8));
        return audio;
    }
    private static String hash(String value) throws Exception {
        byte[] raw = MessageDigest.getInstance("SHA-256").digest(value.getBytes(StandardCharsets.UTF_8));
        StringBuilder out = new StringBuilder();
        for (byte b : raw) out.append(String.format(Locale.ROOT, "%02x", b & 255));
        return out.toString();
    }
}
