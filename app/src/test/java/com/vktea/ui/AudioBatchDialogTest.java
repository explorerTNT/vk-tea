package com.vktea.ui;

import static org.junit.Assert.*;
import static org.robolectric.Shadows.shadowOf;

import android.content.Context;
import android.os.Looper;
import android.view.View;
import android.widget.ListView;
import android.widget.TextView;

import androidx.appcompat.app.AlertDialog;
import androidx.appcompat.app.AppCompatActivity;

import com.vktea.R;
import com.vktea.audio.AudioBatchDownload;
import com.vktea.audio.catalog.VkAudioTrack;
import com.vktea.auth.Session;

import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.Robolectric;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.android.controller.ActivityController;
import org.robolectric.annotation.Config;
import org.robolectric.annotation.LooperMode;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;

@RunWith(RobolectricTestRunner.class)
@Config(sdk = 28)
@LooperMode(LooperMode.Mode.PAUSED)
public class AudioBatchDialogTest {
    private ActivityController<AppCompatActivity> owner;
    private AppCompatActivity activity;
    private AlertDialog dialog;
    private long generation;

    @Before public void setup() {
        Context context = RuntimeEnvironment.getApplication();
        com.vktea.pin.PinGuard.unlock();
        Session.save(context, "synthetic-batch-ui-token", "100");
        generation = Session.generation();
        owner = Robolectric.buildActivity(AppCompatActivity.class).setup();
        activity = owner.get();
    }
    @After public void cleanup() {
        if (dialog != null) dialog.dismiss();
        owner.close();
        Session.clear(RuntimeEnvironment.getApplication());
        shadowOf(Looper.getMainLooper()).idle();
    }

    @Test public void onlyExplicitlySelectedLoadedTracksStartAndExplainMorePages() {
        List<VkAudioTrack> input = Arrays.asList(track(1, true), track(2, false), track(3, true), track(3, true));
        AtomicReference<List<VkAudioTrack>> chosen = new AtomicReference<>();
        AtomicInteger started = new AtomicInteger();
        dialog = AudioBatchDialog.showSelection(activity, input, true, generation, rows -> {
            chosen.set(rows); return AudioBatchDownload.StartResult.STARTED;
        }, started::incrementAndGet);
        shadowOf(Looper.getMainLooper()).idle();
        ListView list = dialog.findViewById(R.id.audio_batch_select_list);
        TextView info = dialog.findViewById(R.id.audio_batch_select_info);
        assertNotNull(list); assertNotNull(info);
        assertNotNull(dialog.findViewById(R.id.audio_batch_select_all_button));
        View neutral = dialog.getButton(AlertDialog.BUTTON_NEUTRAL);
        assertTrue(neutral == null || neutral.getVisibility() != View.VISIBLE);
        assertEquals(2, list.getAdapter().getCount());
        assertTrue(info.getText().toString().contains(activity.getString(R.string.audio_batch_more_available)));
        assertFalse(dialog.getButton(AlertDialog.BUTTON_POSITIVE).isEnabled());
        choose(list, 1, true);
        assertTrue(dialog.getButton(AlertDialog.BUTTON_POSITIVE).isEnabled());
        assertNull(chosen.get());
        dialog.getButton(AlertDialog.BUTTON_POSITIVE).performClick();
        assertNotNull(chosen.get()); assertEquals(1, chosen.get().size());
        assertEquals(3, chosen.get().get(0).id); assertEquals(1, started.get());
    }

    @Test public void appendingSelectedTracksOpensProgressWithoutRestartingDialog() {
        AtomicInteger opened = new AtomicInteger();
        dialog = AudioBatchDialog.showSelection(activity, Arrays.asList(track(1, true)), false, generation,
                rows -> AudioBatchDownload.StartResult.QUEUED, opened::incrementAndGet);
        shadowOf(Looper.getMainLooper()).idle();
        choose(dialog.findViewById(R.id.audio_batch_select_list), 0, true);
        dialog.getButton(AlertDialog.BUTTON_POSITIVE).performClick();
        assertEquals(1, opened.get());
        assertFalse(dialog.isShowing());
    }

    @Test public void selectAllPastTheLimitCannotStartUntilReduced() {
        List<VkAudioTrack> tracks = new ArrayList<>();
        for (int i = 1; i <= 201; i++) tracks.add(track(i, true));
        AtomicInteger attempts = new AtomicInteger();
        dialog = AudioBatchDialog.showSelection(activity, tracks, false, generation, rows -> {
            attempts.incrementAndGet(); return AudioBatchDownload.StartResult.STARTED;
        }, () -> { });
        shadowOf(Looper.getMainLooper()).idle();
        dialog.findViewById(R.id.audio_batch_select_all_button).performClick();
        assertFalse(dialog.getButton(AlertDialog.BUTTON_POSITIVE).isEnabled());
        assertTrue(((TextView) dialog.findViewById(R.id.audio_batch_select_info)).getText().toString()
                .contains(activity.getString(R.string.audio_batch_too_many)));
        ListView list = dialog.findViewById(R.id.audio_batch_select_list);
        choose(list, 200, false);
        assertTrue(dialog.getButton(AlertDialog.BUTTON_POSITIVE).isEnabled());
        dialog.getButton(AlertDialog.BUTTON_POSITIVE).performClick();
        assertEquals(1, attempts.get());
    }

    @Test public void selectionCannotStartAfterAccountChange() {
        AtomicInteger attempts = new AtomicInteger();
        dialog = AudioBatchDialog.showSelection(activity, Arrays.asList(track(1, true)), false, generation, rows -> {
            attempts.incrementAndGet(); return AudioBatchDownload.StartResult.STARTED;
        }, () -> { });
        shadowOf(Looper.getMainLooper()).idle();
        ListView list = dialog.findViewById(R.id.audio_batch_select_list);
        choose(list, 0, true);
        Session.save(RuntimeEnvironment.getApplication(), "other-synthetic-token", "200");
        dialog.getButton(AlertDialog.BUTTON_POSITIVE).performClick();
        assertEquals(0, attempts.get());
        shadowOf(Looper.getMainLooper()).idle();
        assertFalse(dialog.isShowing());
    }

    @Test public void progressDisplaysStatesAndOnlyCancelButtonCancels() throws Exception {
        FakeProgress source = new FakeProgress(state(true, entry(1, AudioBatchDownload.EntryStatus.DOWNLOADING, ""),
                entry(2, AudioBatchDownload.EntryStatus.WAITING, "")));
        dialog = AudioBatchDialog.showProgress(activity, generation, source);
        shadowOf(Looper.getMainLooper()).idle();
        ListView list = dialog.findViewById(R.id.audio_batch_progress_list);
        TextView info = dialog.findViewById(R.id.audio_batch_progress_info);
        assertEquals(2, list.getAdapter().getCount());
        assertTrue(list.getAdapter().getItem(0).toString().contains(activity.getString(R.string.audio_batch_downloading)));
        assertTrue(info.getText().toString().contains(activity.getString(R.string.audio_batch_progress_running)));
        dialog.getButton(AlertDialog.BUTTON_NEGATIVE).performClick();
        shadowOf(Looper.getMainLooper()).idle();
        assertEquals(0, source.cancels); assertEquals(1, source.removes);

        dialog = AudioBatchDialog.showProgress(activity, generation, source);
        shadowOf(Looper.getMainLooper()).idle();
        dialog.getButton(AlertDialog.BUTTON_NEUTRAL).performClick();
        assertEquals(1, source.cancels); assertEquals(generation, source.cancelGeneration);
        source.send(state(false, entry(1, AudioBatchDownload.EntryStatus.SAVED, ""),
                entry(2, AudioBatchDownload.EntryStatus.CANCELLED, "")));
        assertFalse(dialog.getButton(AlertDialog.BUTTON_NEUTRAL).isEnabled());
        assertTrue(((TextView) dialog.findViewById(R.id.audio_batch_progress_info)).getText().toString()
                .contains(activity.getString(R.string.audio_batch_progress_cancelled)));
        assertTrue(((ListView) dialog.findViewById(R.id.audio_batch_progress_list)).getAdapter().getItem(1).toString()
                .contains(activity.getString(R.string.audio_batch_cancelled)));
    }

    private static AudioBatchDownload.Entry entry(int id, AudioBatchDownload.EntryStatus status, String error) throws Exception {
        java.lang.reflect.Constructor<AudioBatchDownload.Entry> constructor = AudioBatchDownload.Entry.class.getDeclaredConstructor(
                String.class, String.class, String.class, AudioBatchDownload.EntryStatus.class, String.class);
        constructor.setAccessible(true);
        return constructor.newInstance("vk-audio:17_" + id, "Трек " + id, "Исполнитель", status, error);
    }
    private static AudioBatchDownload.State state(boolean running, AudioBatchDownload.Entry... entries) throws Exception {
        java.lang.reflect.Constructor<AudioBatchDownload.State> constructor = AudioBatchDownload.State.class.getDeclaredConstructor(boolean.class, List.class);
        constructor.setAccessible(true);
        return constructor.newInstance(running, Arrays.asList(entries));
    }
    private static final class FakeProgress implements AudioBatchDialog.ProgressSource {
        AudioBatchDownload.State state;
        AudioBatchDownload.Listener listener;
        int cancels, removes;
        long cancelGeneration = -1;
        FakeProgress(AudioBatchDownload.State state) { this.state = state; }
        @Override public void observe(AudioBatchDownload.Listener value) { listener = value; value.onChanged(state); }
        @Override public void removeListener(AudioBatchDownload.Listener value) { if (listener == value) listener = null; removes++; }
        @Override public void cancel(Context context, long generation) { cancels++; cancelGeneration = generation; }
        void send(AudioBatchDownload.State value) { state = value; if (listener != null) listener.onChanged(value); }
    }

    private static void choose(ListView list, int index, boolean value) {
        View row = list.getAdapter().getView(index, null, list);
        if (list.isItemChecked(index) != value) list.performItemClick(row, index, list.getAdapter().getItemId(index));
        assertEquals(value, list.isItemChecked(index));
    }
    private static VkAudioTrack track(long id, boolean available) {
        return new VkAudioTrack(id, 17, "Исполнитель", "Трек " + id, 100, "", "", available);
    }
}
