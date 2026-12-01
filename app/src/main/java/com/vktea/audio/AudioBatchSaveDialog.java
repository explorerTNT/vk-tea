package com.vktea.audio;

import android.app.Activity;
import android.widget.Button;
import androidx.appcompat.app.AlertDialog;
import androidx.media3.common.MediaItem;
import androidx.media3.common.util.UnstableApi;
import com.vktea.R;
import com.vktea.auth.Session;
import java.util.ArrayList;
import java.util.List;

/** A detachable view of the process-local batch queue; closing it does not cancel work. */
@UnstableApi
public final class AudioBatchSaveDialog {
    private AudioBatchSaveDialog() { }

    public static void show(Activity activity, List<MediaItem> selected, boolean hasMore, long generation) {
        show(activity, selected, hasMore, generation, AudioBatchQueue.get(activity.getApplicationContext()));
    }

    public static void showLibrary(Activity activity, long generation) {
        showLibrary(activity, generation, AudioBatchQueue.get(activity.getApplicationContext()));
    }

    static void showLibrary(Activity activity, long generation, AudioBatchQueue queue) {
        showInternal(activity, new ArrayList<>(), false, generation, queue, true);
    }

    static void show(Activity activity, List<MediaItem> selected, boolean hasMore, long generation,
                     AudioBatchQueue queue) {
        showInternal(activity, selected, hasMore, generation, queue, false);
    }

    private static void showInternal(Activity activity, List<MediaItem> selected, boolean hasMore,
                                     long generation, AudioBatchQueue queue, boolean libraryDialog) {
        final List<MediaItem> snapshot = new ArrayList<>(selected);
        final AlertDialog dialog = new AlertDialog.Builder(activity)
                .setTitle(R.string.audio_batch_title)
                .setMessage(selectionText(activity, snapshot.size(), hasMore, libraryDialog))
                .setPositiveButton(R.string.audio_batch_start, null)
                .setNeutralButton(R.string.audio_batch_cancel, null)
                .setNegativeButton(R.string.audio_batch_close, null)
                .create();
        final AudioBatchQueue.Listener listener = state -> {
            if (!dialog.isShowing() || activity.isFinishing() || activity.isDestroyed()) return;
            render(activity, dialog, state, snapshot.size(), hasMore, generation, libraryDialog);
        };
        final Runnable sessionListener = () -> {
            if (generation != Session.generation() && dialog.isShowing()) dialog.dismiss();
        };
        dialog.setOnDismissListener(ignored -> {
            Session.removeChangeListener(sessionListener);
            queue.removeListener(listener);
        });
        dialog.setOnShowListener(ignored -> {
            if (!dialog.isShowing()) return;
            if (Session.generation() != generation || !Session.isAuthorized(activity)) {
                dialog.dismiss();
                return;
            }
            Button start = dialog.getButton(AlertDialog.BUTTON_POSITIVE);
            Button cancel = dialog.getButton(AlertDialog.BUTTON_NEUTRAL);
            start.setOnClickListener(v -> {
                if (Session.generation() != generation || !Session.isAuthorized(activity)) {
                    dialog.setMessage(activity.getString(R.string.audio_batch_session_changed));
                    start.setEnabled(false);
                    return;
                }
                if (!(libraryDialog ? queue.startLibrary(generation) : queue.start(snapshot, generation))) {
                    dialog.setMessage(activity.getString(R.string.audio_batch_start_failed));
                }
            });
            cancel.setOnClickListener(v -> queue.cancel());
            queue.addListener(listener);
            render(activity, dialog, queue.snapshot(), snapshot.size(), hasMore, generation, libraryDialog);
        });
        Session.addChangeListener(sessionListener);
        try {
            dialog.show();
            if (Session.generation() != generation || !Session.isAuthorized(activity)) dialog.dismiss();
        } catch (RuntimeException error) {
            Session.removeChangeListener(sessionListener);
            queue.removeListener(listener);
            throw error;
        }
    }

    private static String selectionText(Activity activity, int count, boolean hasMore, boolean libraryDialog) {
        if (libraryDialog) return activity.getString(R.string.audio_batch_library_selection);
        String selection = activity.getString(R.string.audio_batch_selection, count);
        if (hasMore) selection += "\n" + activity.getString(R.string.audio_batch_partial);
        if (count > AudioBatchQueue.MAX_ITEMS)
            selection += "\n" + activity.getString(R.string.audio_batch_too_many, AudioBatchQueue.MAX_ITEMS);
        return selection;
    }

    private static void render(Activity activity, AlertDialog dialog, AudioBatchQueue.Snapshot state,
                               int count, boolean hasMore, long generation, boolean libraryDialog) {
        boolean running = state.status == AudioBatchQueue.Status.RUNNING;
        boolean busy = running || state.status == AudioBatchQueue.Status.CANCELLING;
        dialog.getButton(AlertDialog.BUTTON_POSITIVE).setEnabled(!busy
                && (libraryDialog || count > 0 && count <= AudioBatchQueue.MAX_ITEMS)
                && generation == Session.generation());
        dialog.getButton(AlertDialog.BUTTON_NEUTRAL).setEnabled(running);
        if (state.status == AudioBatchQueue.Status.IDLE) {
            dialog.setMessage(selectionText(activity, count, hasMore, libraryDialog));
            return;
        }
        int label;
        switch (state.status) {
            case RUNNING: label = R.string.audio_batch_running; break;
            case CANCELLING: label = R.string.audio_batch_cancelling; break;
            case COMPLETED: label = R.string.audio_batch_complete; break;
            case CANCELLED: label = R.string.audio_batch_cancelled; break;
            case SESSION_CHANGED: label = R.string.audio_batch_session_changed; break;
            default: label = R.string.audio_batch_failed;
        }
        String text = activity.getString(label) + "\n" + activity.getString(state.libraryMode
                ? R.string.audio_batch_library_mode : R.string.audio_batch_selection_mode) + "\n";
        if (!state.totalKnown) {
            text += activity.getString(R.string.audio_batch_progress_unknown,
                    state.processed, state.saved, state.skipped, state.failed);
        } else {
            text += activity.getString(state.libraryMode ? R.string.audio_batch_progress_library
                            : R.string.audio_batch_progress,
                    state.processed, state.total, state.saved, state.skipped, state.failed);
        }
        if (running && state.currentTitle != null && !state.currentTitle.isEmpty())
            text += "\n" + state.currentTitle;
        else if (running && state.libraryMode)
            text += "\n" + activity.getString(R.string.audio_batch_library_preparing);
        if (state.message != null && !state.message.isEmpty()) text += "\n" + state.message;
        if (!busy) text += "\n\n" + selectionText(activity, count, hasMore, libraryDialog);
        dialog.setMessage(text);
    }
}
