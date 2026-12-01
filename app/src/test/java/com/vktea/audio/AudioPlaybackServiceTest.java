package com.vktea.audio;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;
import static org.robolectric.Shadows.shadowOf;

import android.app.Application;
import android.content.Context;
import android.content.Intent;
import android.os.Looper;

import androidx.media3.common.MediaItem;
import androidx.media3.common.Player;
import androidx.media3.common.PlaybackException;
import androidx.media3.common.util.UnstableApi;
import androidx.media3.session.MediaSession;

import com.vktea.auth.Session;
import com.vktea.R;

import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.Robolectric;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.android.controller.ServiceController;
import org.robolectric.annotation.Config;
import org.robolectric.shadows.ShadowToast;

@UnstableApi
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 28)
public class AudioPlaybackServiceTest {

    private Context context;
    private ServiceController<AudioPlaybackService> controller;
    private AudioPlaybackService service;

    @Before
    public void setUp() {
        context = RuntimeEnvironment.getApplication();
        Session.save(context, "synthetic-test-session", "test-user");
        shadowOf(Looper.getMainLooper()).idle();
        Application application = RuntimeEnvironment.getApplication();
        // Android grants the merged manifest's signature permission to the app;
        // Robolectric's API 28 permission shadow needs that grant explicitly.
        shadowOf(application).grantPermissions(
                context.getPackageName() + ".DYNAMIC_RECEIVER_NOT_EXPORTED_PERMISSION");
        controller = Robolectric.buildService(AudioPlaybackService.class);
        controller.create();
        service = controller.get();
    }

    @After
    public void tearDown() {
        if (controller != null) {
            controller.destroy();
        }
        context.getSharedPreferences("session", Context.MODE_PRIVATE).edit().clear().commit();
        context.getSharedPreferences("audio_queue_notice", Context.MODE_PRIVATE).edit().clear().commit();
        shadowOf(Looper.getMainLooper()).idle();
    }

    @Test
    public void stopClearsQueueBeforeServiceIsDestroyed() {
        MediaSession session = service.onGetSession(owner());
        assertNotNull(session);
        Player player = session.getPlayer();
        player.setMediaItem(MediaItem.fromUri("content://synthetic.audio/queued"));
        player.play();
        assertTrue(player.getPlayWhenReady());

        AudioPlayback.stop(context);
        shadowOf(Looper.getMainLooper()).idle();

        // A bound service may outlive stopSelf. Playback must already be gone;
        // merely relying on a future onDestroy would leave audio playing.
        assertFalse(player.getPlayWhenReady());
        assertEquals(0, player.getMediaItemCount());
        assertNull(service.onGetSession(owner()));
        assertTrue(shadowOf(service).isStoppedBySelf());
    }

    @Test
    public void authorizationRemovalAlsoStopsPlaybackWithoutUiHelper() {
        Player player = service.onGetSession(owner()).getPlayer();
        player.setMediaItem(MediaItem.fromUri("content://synthetic.audio/queued"));
        player.play();

        // Deliberately bypass Session.clear's UI hook to exercise service-side
        // revocation instead of just testing the stop broadcast twice. Unlike
        // clear(), removing a key also notifies listeners before Android 11.
        context.getSharedPreferences("session", Context.MODE_PRIVATE).edit()
                .remove("access_token").commit();
        shadowOf(Looper.getMainLooper()).idle();

        assertFalse(player.getPlayWhenReady());
        assertEquals(0, player.getMediaItemCount());
        assertNull(service.onGetSession(owner()));
        assertTrue(shadowOf(service).isStoppedBySelf());
    }

    @Test
    public void dismissingIdleTaskDisconnectsSessionAndDropsItsQueue() {
        Player player = service.onGetSession(owner()).getPlayer();
        player.setMediaItem(MediaItem.fromUri("content://synthetic.audio/queued"));
        service.onTaskRemoved(new Intent());

        assertEquals(0, player.getMediaItemCount());
        assertNull(service.onGetSession(owner()));
        assertTrue(shadowOf(service).isStoppedBySelf());
    }

    @Test
    public void serviceDoesNotExposeSessionToAnUntrustedPackage() {
        assertNull(service.onGetSession(AudioSessionCallbackTest.controller(
                context.getPackageName(), false, false)));
        assertNotNull(service.onGetSession(AudioSessionCallbackTest.controller(
                "synthetic.system.controls", false, true)));
    }

    @Test public void restoreReportsExcludedAndUnavailableItems() {
        controller.destroy();
        context.getSharedPreferences("audio_queue", Context.MODE_PRIVATE).edit().putString("state",
                "{\"version\":2,\"account\":\"test-user\",\"excluded\":2,\"index\":0,\"items\":["
                        + "{\"kind\":\"local\",\"uri\":\"content://synthetic.provider/missing\"}]}").commit();
        ShadowToast.reset();
        controller = Robolectric.buildService(AudioPlaybackService.class);
        controller.create();
        service = controller.get();
        assertEquals(1, ShadowToast.shownToastCount());
        assertEquals(context.getString(R.string.audio_queue_items_not_restored, 2, 1), ShadowToast.getTextOfLatestToast());
        assertFalse(service.onGetSession(owner()).getPlayer().getPlayWhenReady());
    }

    @Test public void saveReportsUnsupportedItemOnlyOnceAcrossCheckpoints() {
        ShadowToast.reset();
        Player player = service.onGetSession(owner()).getPlayer();
        player.setMediaItem(MediaItem.fromUri("https://synthetic.invalid/temporary.mp3"));
        shadowOf(Looper.getMainLooper()).idle();
        assertEquals(1, ShadowToast.shownToastCount());
        assertEquals(context.getString(R.string.audio_queue_items_not_saved, 1), ShadowToast.getTextOfLatestToast());
        shadowOf(Looper.getMainLooper()).idleFor(16, java.util.concurrent.TimeUnit.SECONDS);
        assertEquals(1, ShadowToast.shownToastCount());
    }

    @Test public void reportsMissingLocalFilesButNotNetworkErrorsOrVkSources() {
        Player player = service.onGetSession(owner()).getPlayer();
        player.setMediaItem(MediaItem.fromUri("content://synthetic.provider/missing"));
        ShadowToast.reset();
        service.reportLocalPlaybackError(player, new PlaybackException("synthetic", null,
                PlaybackException.ERROR_CODE_IO_FILE_NOT_FOUND));
        assertEquals(context.getString(R.string.audio_local_item_unavailable), ShadowToast.getTextOfLatestToast());
        ShadowToast.reset();
        service.reportLocalPlaybackError(player, new PlaybackException("synthetic", null,
                PlaybackException.ERROR_CODE_IO_NETWORK_CONNECTION_FAILED));
        assertEquals(0, ShadowToast.shownToastCount());
        player.setMediaItem(new MediaItem.Builder().setMediaId("vk-audio:41_9").build());
        service.reportLocalPlaybackError(player, new PlaybackException("synthetic", null,
                PlaybackException.ERROR_CODE_IO_FILE_NOT_FOUND));
        assertEquals(0, ShadowToast.shownToastCount());
    }

    @Test public void failedRestoreLeavesNoticeForTheActiveAccount() {
        ShadowToast.reset();
        service.reportRestoredQueue(new AudioQueueStore.Result(0, 0, true));
        assertEquals(context.getString(R.string.audio_queue_state_failed), ShadowToast.getTextOfLatestToast());
        AudioQueueNotice.Notice notice = AudioQueueNotice.consume(context, "test-user");
        assertNotNull(notice);
        assertTrue(notice.failed);
        assertNull(AudioQueueNotice.consume(context, "test-user"));
    }

    @Test public void failedRestorePreservesSnapshotUntilUserSetsANewQueue() {
        String oldSnapshot = "synthetic original state";
        context.getSharedPreferences("audio_queue", Context.MODE_PRIVATE).edit()
                .putString("state", oldSnapshot).commit();
        service.reportRestoredQueue(new AudioQueueStore.Result(0, 0, true));

        shadowOf(Looper.getMainLooper()).idleFor(16, java.util.concurrent.TimeUnit.SECONDS);
        assertEquals(oldSnapshot, context.getSharedPreferences("audio_queue", Context.MODE_PRIVATE)
                .getString("state", null));

        service.onGetSession(owner()).getPlayer().setMediaItem(
                new MediaItem.Builder().setMediaId("vk-audio:41_9").build());
        shadowOf(Looper.getMainLooper()).idle();
        assertTrue(context.getSharedPreferences("audio_queue", Context.MODE_PRIVATE)
                .getString("state", "").contains("vk-audio:41_9"));
    }

    private MediaSession.ControllerInfo owner() {
        return AudioSessionCallbackTest.controller(context.getPackageName(), true, false);
    }
}
