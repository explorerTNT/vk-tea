package com.vktea.audio;

import static org.junit.Assert.*;
import static org.robolectric.Shadows.shadowOf;

import android.app.Application;
import android.content.Context;
import android.os.Looper;
import androidx.media3.common.util.UnstableApi;
import com.vktea.auth.Session;
import com.vktea.audio.catalog.VkAudioTrack;
import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.Robolectric;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.android.controller.ServiceController;
import org.robolectric.annotation.Config;
import org.robolectric.util.ReflectionHelpers;
import java.util.Map;

@UnstableApi
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 28)
public class ArtworkSessionIsolationTest {
    private static final String ID = "vk-audio:42_8";
    private static final String URL = "https://sun9.userapi.com/synthetic-cover.jpg";
    private Context context;

    @Before public void setup() {
        context = RuntimeEnvironment.getApplication();
        Session.clear(context);
        shadowOf(Looper.getMainLooper()).idle();
    }

    @After public void cleanup() {
        Session.clear(context);
        shadowOf(Looper.getMainLooper()).idle();
    }

    @SuppressWarnings("unchecked") private static int storedByteEntries() {
        return ((Map<String, byte[]>) ReflectionHelpers.getStaticField(CurrentAudioArtwork.class, "CACHE")).size();
    }

    @Test public void sessionChangeImmediatelyDropsUrlAndByteCaches() {
        long generation = Session.generation();
        assertTrue(AudioArtworkSources.remember(ID, URL, generation));
        CurrentAudioArtwork.activate(ID);
        CurrentAudioArtwork.publish(ID, generation, new byte[]{1, 2, 3});
        assertEquals(1, storedByteEntries());
        assertEquals(URL, AudioArtworkSources.get(ID));
        Session.save(context, "synthetic-token", "1");
        assertEquals(0, storedByteEntries()); // Inspect before any lazy get/refresh.
        assertNull(AudioArtworkSources.get(ID));
        assertFalse(AudioArtworkSources.remember(ID, URL, generation));
        CurrentAudioArtwork.publish(ID, generation, new byte[]{4});
        assertEquals(0, storedByteEntries());
    }

    @Test public void oldTrackObjectCannotRegisterArtworkUnderNewSession() {
        Session.save(context, "synthetic-one", "1");
        long oldGeneration = Session.generation();
        VkAudioTrack old = new VkAudioTrack(8, 42, "artist", "title", 10, "", "", true, 0, URL);
        Session.save(context, "synthetic-two", "1");
        assertNotEquals(oldGeneration, Session.generation());
        old.toMediaItem();
        assertNull(AudioArtworkSources.get(ID));
        assertFalse(AudioArtworkSources.remember(ID, URL, oldGeneration));
        assertTrue(AudioArtworkSources.remember(ID, URL, Session.generation()));
        assertEquals(URL, AudioArtworkSources.get(ID));
    }

    @Test public void stoppingServiceClearsCachesWithoutWaitingForSessionChange() {
        Session.save(context, "synthetic-token", "1");
        Application application = RuntimeEnvironment.getApplication();
        shadowOf(application).grantPermissions(context.getPackageName() + ".DYNAMIC_RECEIVER_NOT_EXPORTED_PERMISSION");
        ServiceController<AudioPlaybackService> service = Robolectric.buildService(AudioPlaybackService.class).create();
        long generation = Session.generation();
        try {
            assertTrue(AudioArtworkSources.remember(ID, URL, generation));
            CurrentAudioArtwork.activate(ID);
            CurrentAudioArtwork.publish(ID, generation, new byte[]{1, 2, 3});
            assertEquals(1, storedByteEntries());
            service.destroy();
            assertEquals(generation, Session.generation());
            assertEquals(0, storedByteEntries());
            assertNull(AudioArtworkSources.get(ID));
        } finally { /* The service has already been destroyed. */ }
    }
}
