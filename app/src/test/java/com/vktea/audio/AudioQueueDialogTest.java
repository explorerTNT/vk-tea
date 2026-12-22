package com.vktea.audio;

import static org.junit.Assert.*;
import static org.robolectric.Shadows.shadowOf;

import android.app.Application;
import android.content.Context;
import android.os.Bundle;
import android.os.Looper;
import android.view.View;
import android.widget.ListView;

import androidx.appcompat.app.AlertDialog;
import androidx.appcompat.app.AppCompatActivity;
import androidx.media3.common.MediaItem;
import androidx.media3.common.MediaMetadata;
import androidx.media3.common.Player;
import androidx.media3.common.util.UnstableApi;
import androidx.media3.exoplayer.ExoPlayer;
import androidx.media3.session.MediaController;
import androidx.media3.session.MediaSession;

import com.google.common.util.concurrent.ListenableFuture;
import com.vktea.R;
import com.vktea.auth.Session;

import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.Robolectric;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.android.controller.ActivityController;
import org.robolectric.android.controller.ServiceController;
import org.robolectric.annotation.Config;
import org.robolectric.annotation.LooperMode;
import org.robolectric.shadows.ShadowDialog;

import java.util.Arrays;
import java.util.concurrent.TimeUnit;

@UnstableApi
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 28)
@LooperMode(LooperMode.Mode.PAUSED)
public class AudioQueueDialogTest {
    private Context context;
    private ActivityController<Host> host;
    private ExoPlayer player;

    @Before public void setup() {
        context = RuntimeEnvironment.getApplication();
        context.getSharedPreferences("session", Context.MODE_PRIVATE).edit().clear().commit();
        context.getSharedPreferences("audio_queue", Context.MODE_PRIVATE).edit().clear().commit();
        Session.save(context, "synthetic-token", "41");
        shadowOf(Looper.getMainLooper()).idle();
        host = Robolectric.buildActivity(Host.class).setup().visible();
        player = new ExoPlayer.Builder(context).build();
    }

    @After public void cleanup() {
        for (android.app.Dialog dialog : new java.util.ArrayList<>(ShadowDialog.getShownDialogs()))
            if (dialog.isShowing()) dialog.dismiss();
        player.release();
        host.close();
        context.getSharedPreferences("session", Context.MODE_PRIVATE).edit().clear().commit();
        context.getSharedPreferences("audio_queue", Context.MODE_PRIVATE).edit().clear().commit();
        shadowOf(Looper.getMainLooper()).idle();
    }

    @Test public void movingKeepsCurrentItemPositionAndPlaybackModes() {
        player.setMediaItems(Arrays.asList(item("1", "First"), item("2", "Current"), item("3", "Third")), 1, 27000);
        player.setRepeatMode(Player.REPEAT_MODE_ONE);
        player.setShuffleModeEnabled(true);
        AudioUi.showQueue(host.get(), player);
        AlertDialog dialog = latest();
        row(dialog, 1).findViewById(R.id.queue_up).performClick();
        shadowOf(Looper.getMainLooper()).idle();
        assertEquals("2", player.getMediaItemAt(0).mediaId);
        assertEquals("2", player.getCurrentMediaItem().mediaId);
        assertEquals(27000, player.getCurrentPosition());
        assertFalse(player.getPlayWhenReady());
        assertEquals(Player.REPEAT_MODE_ONE, player.getRepeatMode());
        assertTrue(player.getShuffleModeEnabled());
        assertTrue(dialog.isShowing());
    }

    @Test public void styleBQueueMarksCurrentRowAndKeepsReorderAndConfirmation() {
        android.content.SharedPreferences prefs = context.getSharedPreferences("appearance", Context.MODE_PRIVATE);
        boolean old = prefs.getBoolean("style_b", false);
        prefs.edit().putBoolean("style_b", true).commit();
        try {
            player.setMediaItems(Arrays.asList(item("1", "Current"), item("2", "Next")), 0, 1000);
            AudioUi.showQueue(host.get(), player);
            AlertDialog queue = latest();
            View current = row(queue, 0), next = row(queue, 1);
            assertEquals(View.VISIBLE, current.findViewById(R.id.queue_style_b_current).getVisibility());
            assertEquals(View.GONE, next.findViewById(R.id.queue_style_b_current).getVisibility());
            assertFalse(current.findViewById(R.id.queue_delete).isEnabled());
            next.findViewById(R.id.queue_up).performClick();
            shadowOf(Looper.getMainLooper()).idle();
            assertEquals("2", player.getMediaItemAt(0).mediaId);
            assertEquals("1", player.getCurrentMediaItem().mediaId);
            assertFalse(player.getPlayWhenReady());
            row(queue, 0).findViewById(R.id.queue_delete).performClick();
            AlertDialog confirmation = latest();
            assertTrue(confirmation.isShowing());
            confirmation.getButton(AlertDialog.BUTTON_NEGATIVE).performClick();
            assertEquals(2, player.getMediaItemCount());
        } finally {
            prefs.edit().putBoolean("style_b", old).commit();
        }
    }

    @Test public void staleDeleteConfirmationDoesNotRemoveReplacement() {
        player.setMediaItems(Arrays.asList(item("1", "First"), item("2", "Target"), item("3", "Third")));
        AudioUi.showQueue(host.get(), player);
        AlertDialog queue = latest();
        row(queue, 1).findViewById(R.id.queue_delete).performClick();
        AlertDialog confirm = latest();
        assertTrue(confirm.isShowing());
        player.removeMediaItem(1);
        shadowOf(Looper.getMainLooper()).idle();
        confirm.getButton(AlertDialog.BUTTON_POSITIVE).performClick();
        shadowOf(Looper.getMainLooper()).idle();
        assertEquals(2, player.getMediaItemCount());
        assertEquals("3", player.getMediaItemAt(1).mediaId);
    }

    @Test public void duplicateIdsKeepTheirWindowIdentityAfterEarlierItemRemoved() {
        player.setMediaItems(Arrays.asList(item("same", "First copy"), item("same", "Second copy"), item("3", "Third")));
        AudioUi.showQueue(host.get(), player);
        AlertDialog queue = latest();
        View captured = row(queue, 1);
        player.removeMediaItem(0);
        captured.findViewById(R.id.queue_select).performClick();
        assertEquals("Second copy", String.valueOf(player.getCurrentMediaItem().mediaMetadata.title));
        assertEquals(0, player.getCurrentMediaItemIndex());
    }

    @Test public void accountChangeClosesDialogAndRejectsOldConfirmation() {
        player.setMediaItems(Arrays.asList(item("1", "First"), item("2", "Second")));
        AudioUi.showQueue(host.get(), player);
        AlertDialog queue = latest();
        row(queue, 1).findViewById(R.id.queue_delete).performClick();
        AlertDialog confirm = latest();
        Session.save(context, "other-synthetic-token", "42");
        confirm.getButton(AlertDialog.BUTTON_POSITIVE).performClick();
        shadowOf(Looper.getMainLooper()).idle();
        assertEquals(2, player.getMediaItemCount());
        assertFalse(queue.isShowing());
    }

    @Test public void currentTrackCannotBeDeletedEvenIfItChangesWhileConfirmationIsOpen() {
        player.setMediaItems(Arrays.asList(item("1", "First"), item("2", "Second")));
        AudioUi.showQueue(host.get(), player);
        AlertDialog queue = latest();
        assertFalse(row(queue, 0).findViewById(R.id.queue_delete).isEnabled());
        row(queue, 1).findViewById(R.id.queue_delete).performClick();
        AlertDialog confirmation = latest();
        player.seekToDefaultPosition(1);
        confirmation.getButton(AlertDialog.BUTTON_POSITIVE).performClick();
        shadowOf(Looper.getMainLooper()).idle();
        assertEquals(2, player.getMediaItemCount());
        assertEquals("2", player.getCurrentMediaItem().mediaId);
    }

    @Test public void revokedSessionCannotOpenQueueOrDeleteFromAnOldConfirmation() {
        player.setMediaItems(Arrays.asList(item("1", "First"), item("2", "Second")));
        AudioUi.showQueue(host.get(), player);
        AlertDialog queue = latest();
        row(queue, 1).findViewById(R.id.queue_delete).performClick();
        AlertDialog confirmation = latest();
        Session.clear(context);
        confirmation.getButton(AlertDialog.BUTTON_POSITIVE).performClick();
        shadowOf(Looper.getMainLooper()).idle();
        assertEquals(2, player.getMediaItemCount());
        assertFalse(queue.isShowing());
        int shown = ShadowDialog.getShownDialogs().size();
        AudioUi.showQueue(host.get(), player);
        assertEquals(shown, ShadowDialog.getShownDialogs().size());
    }

    @Test public void realControllerMovesQueueWithoutStartingOrLosingPosition() throws Exception {
        shadowOf((Application) context).grantPermissions(context.getPackageName() + ".DYNAMIC_RECEIVER_NOT_EXPORTED_PERMISSION");
        ServiceController<AudioPlaybackService> service = Robolectric.buildService(AudioPlaybackService.class).create();
        ListenableFuture<MediaController> future = null;
        try {
            MediaSession session = service.get().onGetSession(AudioSessionCallbackTest.controller(context.getPackageName(), true, false));
            assertNotNull(session);
            Player source = session.getPlayer();
            source.setMediaItems(Arrays.asList(vk(1), vk(2), vk(3)), 1, 27000);
            future = new MediaController.Builder(context, session.getToken()).buildAsync();
            ListenableFuture<MediaController> connection = future;
            await(connection::isDone);
            MediaController controller = future.get();
            await(() -> controller.isConnected() && controller.getMediaItemCount() == 3);
            AudioUi.showQueue(host.get(), controller);
            AlertDialog queue = latest();
            row(queue, 1).findViewById(R.id.queue_up).performClick();
            await(() -> "vk-audio:41_2".equals(source.getMediaItemAt(0).mediaId));
            assertEquals("vk-audio:41_2", source.getCurrentMediaItem().mediaId);
            assertEquals(27000, source.getCurrentPosition());
            assertFalse(source.getPlayWhenReady());
            assertTrue(queue.isShowing());
            queue.dismiss();
        } finally {
            if (future != null) MediaController.releaseFuture(future);
            service.destroy();
            shadowOf(Looper.getMainLooper()).idle();
        }
    }

    private static MediaItem item(String id, String title) {
        return new MediaItem.Builder().setMediaId(id).setUri("content://synthetic/" + id + "/" + title.replace(' ', '_'))
                .setMediaMetadata(new MediaMetadata.Builder().setTitle(title).build()).build();
    }
    private static MediaItem vk(int id) { return new MediaItem.Builder().setMediaId("vk-audio:41_" + id).build(); }
    private static AlertDialog latest() { return (AlertDialog) ShadowDialog.getLatestDialog(); }
    private static View row(AlertDialog dialog, int position) {
        ListView list = dialog.getListView();
        assertNotNull(list);
        return list.getAdapter().getView(position, null, list);
    }
    private interface Check { boolean value(); }
    private static void await(Check check) throws Exception {
        long end = System.nanoTime() + TimeUnit.SECONDS.toNanos(5);
        while (!check.value() && System.nanoTime() < end) { shadowOf(Looper.getMainLooper()).idle(); Thread.sleep(5); }
        assertTrue("Timed out waiting for controller", check.value());
    }
    public static class Host extends AppCompatActivity {
        @Override protected void onCreate(Bundle state) { setTheme(R.style.Theme_VKTea); super.onCreate(state); }
    }
}
