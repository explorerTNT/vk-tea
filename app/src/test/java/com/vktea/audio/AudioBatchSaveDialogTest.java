package com.vktea.audio;

import static org.junit.Assert.*;
import static org.robolectric.Shadows.shadowOf;

import android.os.Handler;
import android.os.Looper;
import android.widget.TextView;
import androidx.appcompat.app.AlertDialog;
import androidx.appcompat.app.AppCompatActivity;
import androidx.media3.common.MediaItem;
import androidx.media3.common.MediaMetadata;
import androidx.media3.common.util.UnstableApi;
import com.vktea.R;
import com.vktea.auth.Session;
import java.util.Collections;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.Robolectric;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;
import org.robolectric.annotation.LooperMode;
import org.robolectric.shadows.ShadowDialog;

/** Fake queue backend only; no external storage, transport or real account is used. */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 28)
@LooperMode(LooperMode.Mode.PAUSED)
@androidx.annotation.OptIn(markerClass = UnstableApi.class)
public class AudioBatchSaveDialogTest {
    @Test public void showsLoadedOnlyScopeAndAllowsCancellationWithoutClosing() {
        AppCompatActivity activity = Robolectric.buildActivity(AppCompatActivity.class).setup().get();
        Session.save(activity, "synthetic-token", "41");
        FakeBackend backend = new FakeBackend(activity);
        AudioBatchQueue queue = new AudioBatchQueue(backend, new Handler(Looper.getMainLooper()));
        MediaItem track = new MediaItem.Builder().setMediaId("vk-audio:41_1")
                .setMediaMetadata(new MediaMetadata.Builder().setTitle("Synthetic track").setIsPlayable(true).build()).build();
        AudioBatchSaveDialog.show(activity, Collections.singletonList(track), true, Session.generation(), queue);
        shadowOf(Looper.getMainLooper()).idle();
        AlertDialog dialog = (AlertDialog) ShadowDialog.getLatestDialog();
        assertTrue(message(dialog).contains(activity.getString(R.string.audio_batch_partial)));
        assertTrue(dialog.getButton(AlertDialog.BUTTON_POSITIVE).isEnabled());
        assertFalse(dialog.getButton(AlertDialog.BUTTON_NEUTRAL).isEnabled());

        dialog.getButton(AlertDialog.BUTTON_POSITIVE).performClick();
        shadowOf(Looper.getMainLooper()).idle();
        assertTrue(message(dialog).contains("Synthetic track"));
        assertFalse(dialog.getButton(AlertDialog.BUTTON_POSITIVE).isEnabled());
        assertTrue(dialog.getButton(AlertDialog.BUTTON_NEUTRAL).isEnabled());
        dialog.getButton(AlertDialog.BUTTON_NEUTRAL).performClick();
        assertTrue(backend.cancelled);
        assertTrue(dialog.isShowing());
        assertFalse(dialog.getButton(AlertDialog.BUTTON_NEUTRAL).isEnabled());
        backend.completion.complete(false, "");
        shadowOf(Looper.getMainLooper()).idle();
        assertTrue(message(dialog).contains(activity.getString(R.string.audio_batch_cancelled)));
        dialog.dismiss();
        activity.finish();
    }

    @Test public void staleSelectionCannotStartAfterAccountSwitch() {
        AppCompatActivity activity = Robolectric.buildActivity(AppCompatActivity.class).setup().get();
        Session.save(activity, "synthetic-token", "41");
        FakeBackend backend = new FakeBackend(activity);
        AudioBatchQueue queue = new AudioBatchQueue(backend, new Handler(Looper.getMainLooper()));
        MediaItem track = new MediaItem.Builder().setMediaId("vk-audio:41_1").build();
        AudioBatchSaveDialog.show(activity, Collections.singletonList(track), false, Session.generation(), queue);
        shadowOf(Looper.getMainLooper()).idle();
        AlertDialog dialog = (AlertDialog) ShadowDialog.getLatestDialog();
        Session.save(activity, "synthetic-token-new", "42");
        dialog.getButton(AlertDialog.BUTTON_POSITIVE).performClick();
        assertNull(backend.completion);
        shadowOf(Looper.getMainLooper()).idle();
        assertNull(backend.completion);
        assertFalse(dialog.isShowing());
        activity.finish();
    }

    @Test public void oversizedSelectionExplainsLimitAndCannotStart() {
        AppCompatActivity activity = Robolectric.buildActivity(AppCompatActivity.class).setup().get();
        Session.save(activity, "synthetic-token", "41");
        FakeBackend backend = new FakeBackend(activity);
        AudioBatchQueue queue = new AudioBatchQueue(backend, new Handler(Looper.getMainLooper()));
        MediaItem track = new MediaItem.Builder().setMediaId("vk-audio:41_1").build();
        AudioBatchSaveDialog.show(activity, Collections.nCopies(AudioBatchQueue.MAX_ITEMS + 1, track),
                false, Session.generation(), queue);
        shadowOf(Looper.getMainLooper()).idle();
        AlertDialog dialog = (AlertDialog) ShadowDialog.getLatestDialog();
        assertTrue(message(dialog).contains(activity.getString(R.string.audio_batch_too_many, AudioBatchQueue.MAX_ITEMS)));
        assertFalse(dialog.getButton(AlertDialog.BUTTON_POSITIVE).isEnabled());
        assertNull(backend.completion);
        dialog.dismiss();
        activity.finish();
    }

    @Test public void libraryStartsWithoutVisibleRowsShowsUnknownTotalAndCanBeCancelled() {
        AppCompatActivity activity = Robolectric.buildActivity(AppCompatActivity.class).setup().get();
        Session.save(activity, "synthetic-token", "41");
        FakeBackend backend = new FakeBackend(activity);
        AudioBatchQueue queue = new AudioBatchQueue(backend, new Handler(Looper.getMainLooper()));
        AudioBatchSaveDialog.showLibrary(activity, Session.generation(), queue);
        shadowOf(Looper.getMainLooper()).idle();
        AlertDialog dialog = (AlertDialog) ShadowDialog.getLatestDialog();
        assertTrue(message(dialog).contains(activity.getString(R.string.audio_batch_library_selection)));
        assertTrue(dialog.getButton(AlertDialog.BUTTON_POSITIVE).isEnabled());
        dialog.getButton(AlertDialog.BUTTON_POSITIVE).performClick();
        shadowOf(Looper.getMainLooper()).idle();
        assertNotNull(backend.pageCompletion);
        assertTrue(message(dialog).contains(activity.getString(R.string.audio_batch_library_mode)));
        assertTrue(message(dialog).contains(activity.getString(R.string.audio_batch_progress_unknown, 0, 0, 0, 0)));
        assertFalse(message(dialog).contains("из 0"));
        dialog.getButton(AlertDialog.BUTTON_NEUTRAL).performClick();
        assertTrue(backend.pageCancelled);
        dialog.dismiss();
        activity.finish();
    }

    @Test public void loadedRowsDialogReportsCurrentlyRunningLibraryAndPageFailure() {
        AppCompatActivity activity = Robolectric.buildActivity(AppCompatActivity.class).setup().get();
        Session.save(activity, "synthetic-token", "41");
        FakeBackend backend = new FakeBackend(activity);
        AudioBatchQueue queue = new AudioBatchQueue(backend, new Handler(Looper.getMainLooper()));
        assertTrue(queue.startLibrary(Session.generation()));
        shadowOf(Looper.getMainLooper()).idle();
        MediaItem track = new MediaItem.Builder().setMediaId("vk-audio:41_1").build();
        AudioBatchSaveDialog.show(activity, Collections.singletonList(track), false, Session.generation(), queue);
        shadowOf(Looper.getMainLooper()).idle();
        AlertDialog dialog = (AlertDialog) ShadowDialog.getLatestDialog();
        assertTrue(message(dialog).contains(activity.getString(R.string.audio_batch_library_mode)));
        assertFalse(dialog.getButton(AlertDialog.BUTTON_POSITIVE).isEnabled());
        backend.pageCompletion.error();
        shadowOf(Looper.getMainLooper()).idle();
        assertTrue(message(dialog).contains(activity.getString(R.string.audio_batch_failed)));
        assertTrue(message(dialog).contains(activity.getString(R.string.audio_batch_library_mode)));
        dialog.dismiss();
        activity.finish();
    }

    private static String message(AlertDialog dialog) {
        return ((TextView) dialog.findViewById(android.R.id.message)).getText().toString();
    }

    private static final class FakeBackend implements AudioBatchQueue.Backend {
        final AppCompatActivity activity;
        AudioBatchQueue.Completion completion;
        AudioBatchQueue.PageCompletion pageCompletion;
        boolean pageCancelled;
        boolean cancelled;
        FakeBackend(AppCompatActivity activity) { this.activity = activity; }
        @Override public long session() { return Session.generation(); }
        @Override public boolean authorized() { return Session.isAuthorized(activity); }
        @Override public long freeBytes() { return Long.MAX_VALUE; }
        @Override public boolean isSaved(String id) { return false; }
        @Override public void openLibrary() { }
        @Override public AudioBatchQueue.Request loadLibraryPage(int offset, int count, long generation,
                                                                 AudioBatchQueue.PageCompletion callback) {
            pageCompletion = callback;
            return () -> pageCancelled = true;
        }
        @Override public AudioBatchQueue.StartResult start(MediaItem item, long expectedSession, AudioBatchQueue.Completion callback) {
            completion = callback;
            return new AudioBatchQueue.StartResult(AudioBatchQueue.StartStatus.STARTED, () -> cancelled = true);
        }
        @Override public String text(int resource) { return activity.getString(resource); }
    }
}
