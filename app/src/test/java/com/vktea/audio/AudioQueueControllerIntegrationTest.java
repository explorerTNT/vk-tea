package com.vktea.audio;

import static org.junit.Assert.*;
import static org.robolectric.Shadows.shadowOf;

import android.app.Application;
import android.content.Context;
import android.os.Looper;

import androidx.media3.common.MediaItem;
import androidx.media3.common.Player;
import androidx.media3.common.util.UnstableApi;
import androidx.media3.session.MediaController;
import androidx.media3.session.MediaSession;

import com.google.common.util.concurrent.ListenableFuture;
import com.vktea.audio.catalog.VkAudioTrack;
import com.vktea.auth.Session;

import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.Robolectric;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.android.controller.ServiceController;
import org.robolectric.annotation.Config;
import org.robolectric.annotation.LooperMode;

import java.util.Collections;
import java.util.concurrent.TimeUnit;

/** Real controller, service and callback; the paused player never opens a network source. */
@UnstableApi
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 28)
@LooperMode(LooperMode.Mode.PAUSED)
public class AudioQueueControllerIntegrationTest {
    @Test public void controllerAddsSanitizedVkItemWithoutStartingOrMovingCurrentTrack() throws Exception {
        Context context = RuntimeEnvironment.getApplication();
        context.getSharedPreferences("session", Context.MODE_PRIVATE).edit().clear().commit();
        context.getSharedPreferences("audio_queue", Context.MODE_PRIVATE).edit().clear().commit();
        Session.save(context, "synthetic-token", "41");
        shadowOf(Looper.getMainLooper()).idle();
        shadowOf((Application) context).grantPermissions(context.getPackageName() + ".DYNAMIC_RECEIVER_NOT_EXPORTED_PERMISSION");
        ServiceController<AudioPlaybackService> serviceController = Robolectric.buildService(AudioPlaybackService.class).create();
        ListenableFuture<MediaController> connection = null;
        try {
            MediaSession session = serviceController.get().onGetSession(
                    AudioSessionCallbackTest.controller(context.getPackageName(), true, false));
            assertNotNull(session);
            Player servicePlayer = session.getPlayer();
            MediaItem initial = new MediaItem.Builder().setMediaId("vk-audio:41_1").build();
            servicePlayer.setMediaItems(Collections.singletonList(initial), 0, 27_000);
            connection = new MediaController.Builder(context, session.getToken()).buildAsync();
            ListenableFuture<MediaController> future = connection;
            await(future::isDone);
            MediaController controller = future.get();
            await(() -> controller.isConnected() && controller.getMediaItemCount() == 1);
            VkAudioTrack track = new VkAudioTrack(2, 41, "Synthetic", "Track", 60,
                    "https://synthetic.invalid/private-url", "synthetic-access-key", true);
            assertEquals(AudioQueueEnqueuer.Result.REQUESTED,
                    AudioQueueEnqueuer.request(context, controller, track, Session.generation()));
            await(() -> servicePlayer.getMediaItemCount() == 2);
            MediaItem added = servicePlayer.getMediaItemAt(1);
            assertEquals("vk-audio:41_2", added.mediaId);
            assertNull(added.localConfiguration);
            assertFalse(String.valueOf(added.mediaMetadata.extras).contains("synthetic-access-key"));
            assertEquals(0, servicePlayer.getCurrentMediaItemIndex());
            assertEquals(27_000, servicePlayer.getCurrentPosition());
            assertFalse(servicePlayer.getPlayWhenReady());
            assertEquals(Player.STATE_IDLE, servicePlayer.getPlaybackState());
        } finally {
            if (connection != null) MediaController.releaseFuture(connection);
            serviceController.destroy();
            context.getSharedPreferences("session", Context.MODE_PRIVATE).edit().clear().commit();
            context.getSharedPreferences("audio_queue", Context.MODE_PRIVATE).edit().clear().commit();
            shadowOf(Looper.getMainLooper()).idle();
        }
    }

    private static void await(Check condition) throws Exception {
        long limit = System.nanoTime() + TimeUnit.SECONDS.toNanos(5);
        while (!condition.get() && System.nanoTime() < limit) {
            shadowOf(Looper.getMainLooper()).idle();
            Thread.sleep(5);
        }
        assertTrue("Timed out waiting for synthetic controller", condition.get());
    }
    private interface Check { boolean get(); }
}
