package com.vktea.ui;

import android.content.Context;
import android.view.View;
import android.view.ViewGroup;
import android.widget.ArrayAdapter;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.ListView;
import android.widget.ProgressBar;
import android.widget.TextView;

import androidx.appcompat.app.AlertDialog;

import com.vktea.R;
import com.vktea.audio.AudioBatchDownload;
import com.vktea.audio.catalog.VkAudioTrack;
import com.vktea.auth.Session;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;

/** Process-local selection and progress views; dismissing a view does not cancel the batch. */
final class AudioBatchDialog {
    interface Starter { AudioBatchDownload.StartResult start(List<VkAudioTrack> tracks); }
    interface ProgressSource {
        void observe(AudioBatchDownload.Listener listener);
        void removeListener(AudioBatchDownload.Listener listener);
        void cancel(Context context, long generation);
    }
    private static final ProgressSource DOWNLOADS = new ProgressSource() {
        @Override public void observe(AudioBatchDownload.Listener listener) { AudioBatchDownload.observe(listener); }
        @Override public void removeListener(AudioBatchDownload.Listener listener) { AudioBatchDownload.removeListener(listener); }
        @Override public void cancel(Context context, long generation) { AudioBatchDownload.cancel(context, generation); }
    };
    private static final int MAX_SELECTION = 200;

    private AudioBatchDialog() { }

    static AlertDialog showSelection(Context context, List<VkAudioTrack> source, boolean hasMore,
                                     long generation, Starter starter, Runnable onStarted) {
        LinkedHashMap<String, VkAudioTrack> distinct = new LinkedHashMap<>();
        for (VkAudioTrack track : source) {
            if (track != null && track.available) distinct.putIfAbsent(track.mediaId(), track);
        }
        List<VkAudioTrack> tracks = new ArrayList<>(distinct.values());
        List<String> labels = new ArrayList<>();
        for (VkAudioTrack track : tracks) labels.add(track.artist + " — " + track.title);

        LinearLayout root = new LinearLayout(context);
        root.setOrientation(LinearLayout.VERTICAL);
        TextView info = new TextView(context);
        info.setId(R.id.audio_batch_select_info);
        int pad = dp(context, 16);
        info.setPadding(pad, pad, pad, dp(context, 8));
        root.addView(info);
        Button all = new Button(context);
        all.setId(R.id.audio_batch_select_all_button);
        all.setAllCaps(false);
        all.setText(R.string.audio_batch_select_all);
        root.addView(all, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        ListView list = new ListView(context);
        list.setId(R.id.audio_batch_select_list);
        list.setChoiceMode(ListView.CHOICE_MODE_MULTIPLE);
        list.setAdapter(new ArrayAdapter<>(context, android.R.layout.simple_list_item_multiple_choice, labels));
        int height = Math.min(dp(context, 280), context.getResources().getDisplayMetrics().heightPixels * 35 / 100);
        root.addView(list, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, height));

        AlertDialog dialog = new AlertDialog.Builder(context).setTitle(R.string.audio_batch_select_title)
                .setView(root).setPositiveButton(R.string.audio_batch_start, null)
                .setNegativeButton(R.string.audio_batch_selection_cancel, null).create();
        Runnable changed = () -> {
            if (generation != Session.generation() && dialog.isShowing()) dialog.dismiss();
        };
        Runnable locked = () -> { if (dialog.isShowing()) dialog.dismiss(); };
        dialog.setOnDismissListener(ignored -> {
            Session.removeChangeListener(changed);
            com.vktea.pin.PinGuard.removeLockListener(locked);
        });
        dialog.setOnShowListener(ignored -> {
            Button start = dialog.getButton(AlertDialog.BUTTON_POSITIVE);
            Runnable render = () -> {
                int count = list.getCheckedItemCount();
                String text = context.getString(R.string.audio_batch_select_info, count, tracks.size());
                if (hasMore) text += "\n" + context.getString(R.string.audio_batch_more_available);
                if (tracks.isEmpty()) text += "\n" + context.getString(R.string.audio_batch_selection_empty);
                if (count > MAX_SELECTION) text += "\n" + context.getString(R.string.audio_batch_too_many);
                info.setText(text);
                start.setEnabled(count > 0 && count <= MAX_SELECTION && generation == Session.generation());
                all.setEnabled(!tracks.isEmpty());
                all.setText(count == tracks.size() && count > 0 ? R.string.audio_batch_clear_selection : R.string.audio_batch_select_all);
            };
            list.setOnItemClickListener((parent, view, position, id) -> render.run());
            all.setOnClickListener(v -> {
                boolean check = list.getCheckedItemCount() != tracks.size();
                for (int i = 0; i < tracks.size(); i++) list.setItemChecked(i, check);
                render.run();
            });
            start.setOnClickListener(v -> {
                if (generation != Session.generation() || !Session.isAuthorized(context)
                        || com.vktea.pin.PinGuard.isLocked(context)) {
                    info.setText(R.string.audio_batch_unavailable); start.setEnabled(false); return;
                }
                List<VkAudioTrack> selected = new ArrayList<>();
                for (int i = 0; i < tracks.size(); i++) if (list.isItemChecked(i)) selected.add(tracks.get(i));
                if (selected.isEmpty() || selected.size() > MAX_SELECTION) { render.run(); return; }
                AudioBatchDownload.StartResult result = starter.start(selected);
                if (result == AudioBatchDownload.StartResult.STARTED || result == AudioBatchDownload.StartResult.QUEUED
                        || result == AudioBatchDownload.StartResult.DUPLICATE) {
                    dialog.dismiss(); onStarted.run();
                } else {
                    info.setText(result == AudioBatchDownload.StartResult.BUSY ? R.string.audio_batch_busy
                            : result == AudioBatchDownload.StartResult.TOO_MANY ? R.string.audio_batch_too_many
                            : R.string.audio_batch_unavailable);
                }
            });
            render.run();
            if (generation != Session.generation() || !Session.isAuthorized(context)
                    || com.vktea.pin.PinGuard.isLocked(context)) dialog.dismiss();
        });
        Session.addChangeListener(changed);
        com.vktea.pin.PinGuard.addLockListener(locked);
        try { dialog.show(); } catch (RuntimeException error) {
            Session.removeChangeListener(changed); com.vktea.pin.PinGuard.removeLockListener(locked); throw error;
        }
        return dialog;
    }

    static AlertDialog showProgress(Context context, long generation) {
        return showProgress(context, generation, DOWNLOADS);
    }

    static AlertDialog showProgress(Context context, long generation, ProgressSource source) {
        LinearLayout root = new LinearLayout(context);
        root.setOrientation(LinearLayout.VERTICAL);
        int pad = dp(context, 16);
        TextView info = new TextView(context);
        info.setId(R.id.audio_batch_progress_info);
        info.setPadding(pad, pad, pad, dp(context, 8));
        root.addView(info);
        ProgressBar progress = new ProgressBar(context, null, android.R.attr.progressBarStyleHorizontal);
        root.addView(progress, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(context, 6)));
        ListView list = new ListView(context);
        list.setId(R.id.audio_batch_progress_list);
        ArrayAdapter<String> rows = new ArrayAdapter<>(context, android.R.layout.simple_list_item_1, new ArrayList<>());
        list.setAdapter(rows);
        int height = Math.min(dp(context, 280), context.getResources().getDisplayMetrics().heightPixels * 35 / 100);
        root.addView(list, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, height));
        AlertDialog dialog = new AlertDialog.Builder(context).setTitle(R.string.audio_batch_progress_title).setView(root)
                .setNeutralButton(R.string.audio_batch_cancel, null).setNegativeButton(R.string.audio_batch_close, null).create();
        AudioBatchDownload.Listener listener = state -> {
            if (!dialog.isShowing() || generation != Session.generation()) return;
            String text = context.getString(R.string.audio_batch_progress_summary, state.completed, state.total,
                    state.saved, state.alreadySaved, state.failed);
            text += "\n\n" + context.getString(state.running ? R.string.audio_batch_progress_running
                    : state.failed > 0 && state.cancelled > 0 ? R.string.audio_batch_progress_stopped
                    : state.cancelled > 0 ? R.string.audio_batch_progress_cancelled : R.string.audio_batch_progress_done);
            info.setText(text);
            progress.setMax(Math.max(1, state.total)); progress.setProgress(state.completed);
            List<String> updatedRows = new ArrayList<>();
            for (AudioBatchDownload.Entry entry : state.entries) {
                String status = context.getString(entryStatus(entry.status));
                if (entry.error != null && !entry.error.isEmpty())
                    status = context.getString(R.string.audio_batch_row_error, status, entry.error);
                updatedRows.add(context.getString(R.string.audio_batch_row, entry.artist, entry.title, status));
            }
            rows.clear();
            rows.addAll(updatedRows);
            Button cancel = dialog.getButton(AlertDialog.BUTTON_NEUTRAL);
            if (cancel != null) cancel.setEnabled(state.running);
        };
        Runnable changed = () -> { if (generation != Session.generation() && dialog.isShowing()) dialog.dismiss(); };
        Runnable locked = () -> { if (dialog.isShowing()) dialog.dismiss(); };
        dialog.setOnDismissListener(ignored -> {
            Session.removeChangeListener(changed);
            com.vktea.pin.PinGuard.removeLockListener(locked);
            source.removeListener(listener);
        });
        dialog.setOnShowListener(ignored -> {
            if (generation != Session.generation() || !Session.isAuthorized(context)
                    || com.vktea.pin.PinGuard.isLocked(context)) { dialog.dismiss(); return; }
            dialog.getButton(AlertDialog.BUTTON_NEUTRAL).setOnClickListener(v -> source.cancel(context, generation));
            source.observe(listener);
        });
        Session.addChangeListener(changed);
        com.vktea.pin.PinGuard.addLockListener(locked);
        try { dialog.show(); } catch (RuntimeException error) {
            Session.removeChangeListener(changed); com.vktea.pin.PinGuard.removeLockListener(locked);
            source.removeListener(listener); throw error;
        }
        return dialog;
    }

    private static int entryStatus(AudioBatchDownload.EntryStatus status) {
        switch (status) {
            case DOWNLOADING: return R.string.audio_batch_downloading;
            case SAVED: return R.string.audio_batch_saved;
            case ALREADY_SAVED: return R.string.audio_batch_already_saved;
            case FAILED: return R.string.audio_batch_failed;
            case CANCELLED: return R.string.audio_batch_cancelled;
            default: return R.string.audio_batch_waiting;
        }
    }
    private static int dp(Context context, int value) {
        return Math.round(context.getResources().getDisplayMetrics().density * value);
    }
}
