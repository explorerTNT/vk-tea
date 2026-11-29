package com.vktea.audio;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotEquals;
import static org.junit.Assert.assertTrue;

import android.content.Context;

import com.vktea.audio.catalog.VkAudioTrack;
import com.vktea.auth.Session;
import com.vktea.msg.MessageLongPoll;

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
import java.util.Collections;

/** Account transitions use synthetic preferences and files; no VK transport is started. */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 28)
@LooperMode(LooperMode.Mode.PAUSED)
public class SessionAudioIsolationTest {
    private Context context;

    @Before public void setUp() {
        context = RuntimeEnvironment.getApplication();
        AudioOfflineCache.setAccountCleanerForTests((app, hash) -> {
            File account = new File(new File(app.getNoBackupFilesDir(), "offline_audio"), hash);
            File[] files = account.listFiles();
            if (files != null) for (File file : files) if (!file.delete()) return false;
            return !account.exists() || account.delete();
        });
        // No real long-poll singleton or network traffic participates in this test.
        ReflectionHelpers.setStaticField(MessageLongPoll.class, "instance", null);
        Session.clear(context);
        awaitCleanup(Session.audioAccountHash("42"));
        awaitCleanup(Session.audioAccountHash("84"));
        Session.save(context, "synthetic-token-a", "42", "synthetic-secret-a");
    }

    @After public void tearDown() {
        Session.clear(context);
        awaitCleanup(Session.audioAccountHash("42"));
        awaitCleanup(Session.audioAccountHash("84"));
        AudioOfflineCache.setAccountCleanerForTests(null);
        ReflectionHelpers.setStaticField(MessageLongPoll.class, "instance", null);
    }

    @Test public void tokenRefreshAndAccountSwitchInvalidateOldGenerationsAndPrivateAudio() throws Exception {
        VkAudioTrack track = new VkAudioTrack(73, 42, "Synthetic artist", "Synthetic title",
                60, "", "synthetic-private-key", true);
        AudioSources.rememberTracks(context, Collections.singletonList(track));
        assertEquals("42_73_synthetic-private-key", AudioSources.apiId(context, track.mediaId()));
        context.getSharedPreferences("audio_queue", Context.MODE_PRIVATE).edit().putString("synthetic", "queued").commit();
        File cached = new File(new File(new File(context.getNoBackupFilesDir(), "offline_audio"),
                Session.audioAccountHash("42")), "synthetic-track.audio");
        File otherCached = new File(new File(new File(context.getNoBackupFilesDir(), "offline_audio"),
                Session.audioAccountHash("84")), "synthetic-track.audio");
        assertTrue(cached.getParentFile().mkdirs() || cached.getParentFile().isDirectory());
        assertTrue(cached.createNewFile());
        assertTrue(otherCached.getParentFile().mkdirs() || otherCached.getParentFile().isDirectory());
        assertTrue(otherCached.createNewFile());
        Session.Snapshot first = Session.snapshot(context);

        // Refreshing the same account revokes old callbacks and access keys, but preserves its cache.
        Session.save(context, "synthetic-token-a2", "42", "synthetic-secret-a");
        Session.Snapshot refreshed = Session.snapshot(context);
        assertNotEquals(first.generation, refreshed.generation);
        assertTrue(cached.exists());
        assertTrue(context.getSharedPreferences("audio_queue", Context.MODE_PRIVATE).contains("synthetic"));
        assertEquals("42_73", AudioSources.apiId(context, track.mediaId()));
        AudioSources.rememberTracks(context, Collections.singletonList(track));
        assertEquals("42_73_synthetic-private-key", AudioSources.apiId(context, track.mediaId()));

        Session.save(context, "synthetic-token-b", "84", "synthetic-secret-b");
        Session.Snapshot other = Session.snapshot(context);
        assertNotEquals(refreshed.generation, other.generation);
        awaitCleanup(Session.audioAccountHash("42"));
        assertFalse(cached.exists());
        assertTrue(otherCached.exists());
        assertFalse(context.getSharedPreferences("audio_queue", Context.MODE_PRIVATE).contains("synthetic"));
        assertEquals("42_73", AudioSources.apiId(context, track.mediaId()));

        // Returning to the former account must not make a previously captured callback valid.
        Session.save(context, "synthetic-token-a", "42", "synthetic-secret-a");
        assertNotEquals(first.generation, Session.generation());
        assertNotEquals(other.generation, Session.generation());
        assertEquals("42_73", AudioSources.apiId(context, track.mediaId()));
        Session.clear(context);
        assertNotEquals(other.generation, Session.generation());
    }

    private void awaitCleanup(String hash) {
        long deadline = System.nanoTime() + java.util.concurrent.TimeUnit.SECONDS.toNanos(5);
        while (Session.audioCleanupPending(context, hash) && System.nanoTime() < deadline) {
            try { Thread.sleep(10); } catch (InterruptedException e) { Thread.currentThread().interrupt(); break; }
        }
        assertFalse("Retirement did not finish", Session.audioCleanupPending(context, hash));
    }
}
