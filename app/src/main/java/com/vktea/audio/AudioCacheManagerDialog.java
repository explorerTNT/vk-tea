package com.vktea.audio;

import android.app.Activity;
import android.text.format.Formatter;
import android.widget.Button;

import androidx.appcompat.app.AlertDialog;
import androidx.media3.common.util.UnstableApi;

import com.vktea.R;
import com.vktea.auth.Session;

import java.lang.ref.WeakReference;

/** Approximate, read-only usage; the calculation never takes the player's cache lock. */
@UnstableApi
public final class AudioCacheManagerDialog {
    private AudioCacheManagerDialog() { }

    public static void show(Activity activity) {
        final long session = Session.generation();
        AlertDialog info = new AlertDialog.Builder(activity)
                .setTitle(R.string.audio_storage_title)
                .setMessage(R.string.audio_storage_loading)
                .setNegativeButton(android.R.string.cancel, null)
                .setPositiveButton(R.string.audio_storage_refresh, null)
                .create();
        Runnable changed = new SessionDismiss(info, session);
        info.setOnDismissListener(ignored -> Session.removeChangeListener(changed));
        info.setOnShowListener(ignored -> {
            Button refresh = info.getButton(AlertDialog.BUTTON_POSITIVE);
            refresh.setOnClickListener(v -> load(activity, info, session));
            load(activity, info, session);
        });
        Session.addChangeListener(changed);
        info.show();
    }

    private static void load(Activity activity, AlertDialog dialog, long session) {
        if (!current(activity, dialog, session)) return;
        dialog.getButton(AlertDialog.BUTTON_POSITIVE).setEnabled(false);
        dialog.setMessage(activity.getString(R.string.audio_storage_loading));
        AudioCacheStorageStats.load(activity.getApplicationContext(), new InspectionCallback(activity, dialog, session));
    }

    /** A slow disk scan must not keep a closed Activity or dialog alive. */
    private static final class InspectionCallback implements AudioCacheStorageStats.Callback {
        private final WeakReference<Activity> activity;
        private final WeakReference<AlertDialog> dialog;
        private final long session;
        InspectionCallback(Activity activity, AlertDialog dialog, long session) {
            this.activity = new WeakReference<>(activity);
            this.dialog = new WeakReference<>(dialog);
            this.session = session;
        }
        @Override public void completed(AudioCacheStorageStats.Result result) {
            Activity host = activity.get();
            AlertDialog window = dialog.get();
            if (host == null || window == null || !current(host, window, session) || result.sessionChanged) return;
            String text = host.getString(R.string.audio_storage_usage, result.tracks,
                    Formatter.formatFileSize(host, result.bytes),
                    Formatter.formatFileSize(host, AudioCacheStorageStats.LIMIT));
            if (result.incomplete) text += "\n" + host.getString(R.string.audio_storage_incomplete);
            window.setMessage(text);
            window.getButton(AlertDialog.BUTTON_POSITIVE).setEnabled(true);
        }
    }

    private static final class SessionDismiss implements Runnable {
        private final WeakReference<AlertDialog> dialog;
        private final long session;
        SessionDismiss(AlertDialog dialog, long session) { this.dialog = new WeakReference<>(dialog); this.session = session; }
        @Override public void run() {
            AlertDialog window = dialog.get();
            if (window == null || Session.generation() != session) {
                if (window != null && window.isShowing()) window.dismiss();
                Session.removeChangeListener(this);
            }
        }
    }

    private static boolean current(Activity activity, AlertDialog dialog, long session) {
        if (activity.isFinishing() || activity.isDestroyed() || !dialog.isShowing()) return false;
        if (Session.generation() == session && Session.isAuthorized(activity)) return true;
        dialog.dismiss();
        return false;
    }
}
