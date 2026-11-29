package com.vktea.audio;

import android.app.Activity;
import android.text.format.Formatter;
import android.widget.Button;
import android.widget.Toast;

import androidx.appcompat.app.AlertDialog;
import androidx.media3.common.util.UnstableApi;

import com.vktea.R;
import com.vktea.auth.Session;

import java.lang.ref.WeakReference;
import java.util.concurrent.atomic.AtomicInteger;

/** Approximate usage and explicitly confirmed, account-scoped cleanup. */
@UnstableApi
public final class AudioCacheManagerDialog {
    private AudioCacheManagerDialog() { }

    public static void show(Activity activity) {
        show(activity, AudioOfflineCache::clearCurrent);
    }

    interface ClearAction {
        void clear(android.content.Context context, long generation, AudioOfflineCache.ClearCallback callback);
    }

    static void show(Activity activity, ClearAction action) {
        final long session = Session.generation();
        AtomicInteger inspection = new AtomicInteger();
        AlertDialog[] confirmation = new AlertDialog[1];
        AlertDialog info = new AlertDialog.Builder(activity)
                .setTitle(R.string.audio_storage_title)
                .setMessage(R.string.audio_storage_loading)
                .setNegativeButton(android.R.string.cancel, null)
                .setPositiveButton(R.string.audio_storage_refresh, null)
                .setNeutralButton(R.string.audio_storage_clear, null)
                .create();
        Runnable changed = new SessionDismiss(info, session);
        info.setOnDismissListener(ignored -> {
            inspection.incrementAndGet();
            if (confirmation[0] != null) confirmation[0].dismiss();
            Session.removeChangeListener(changed);
        });
        info.setOnShowListener(ignored -> {
            Button refresh = info.getButton(AlertDialog.BUTTON_POSITIVE);
            refresh.setOnClickListener(v -> load(activity, info, session, inspection));
            info.getButton(AlertDialog.BUTTON_NEUTRAL).setOnClickListener(v -> {
                if (!current(activity, info, session)) return;
                confirmation[0] = new AlertDialog.Builder(activity)
                        .setTitle(R.string.audio_storage_clear)
                        .setMessage(R.string.audio_storage_clear_confirm)
                        .setNegativeButton(android.R.string.cancel, null)
                        .setPositiveButton(R.string.audio_storage_clear, (dialog, which) -> {
                            if (!current(activity, info, session)) return;
                            inspection.incrementAndGet();
                            info.getButton(AlertDialog.BUTTON_POSITIVE).setEnabled(false);
                            info.getButton(AlertDialog.BUTTON_NEUTRAL).setEnabled(false);
                            info.setMessage(activity.getString(R.string.audio_storage_clearing));
                            action.clear(activity.getApplicationContext(), session,
                                    new ClearCallback(activity, info, session, inspection));
                        }).show();
            });
            load(activity, info, session, inspection);
        });
        Session.addChangeListener(changed);
        info.show();
    }

    private static void load(Activity activity, AlertDialog dialog, long session, AtomicInteger inspection) {
        if (!current(activity, dialog, session)) return;
        int generation = inspection.incrementAndGet();
        dialog.getButton(AlertDialog.BUTTON_POSITIVE).setEnabled(false);
        dialog.getButton(AlertDialog.BUTTON_NEUTRAL).setEnabled(false);
        dialog.setMessage(activity.getString(R.string.audio_storage_loading));
        AudioCacheStorageStats.load(activity.getApplicationContext(), new InspectionCallback(activity, dialog, session, inspection, generation));
    }

    private static final class ClearCallback implements AudioOfflineCache.ClearCallback {
        private final WeakReference<Activity> activity;
        private final WeakReference<AlertDialog> dialog;
        private final long session;
        private final AtomicInteger inspection;
        ClearCallback(Activity activity, AlertDialog dialog, long session, AtomicInteger inspection) {
            this.activity = new WeakReference<>(activity);
            this.dialog = new WeakReference<>(dialog);
            this.session = session;
            this.inspection = inspection;
        }
        @Override public void onComplete(AudioOfflineCache.ClearResult result) {
            Activity host = activity.get();
            AlertDialog window = dialog.get();
            if (host == null || window == null || !current(host, window, session)) return;
            if (result == AudioOfflineCache.ClearResult.CLEARED) {
                Toast.makeText(host, R.string.audio_storage_cleared, Toast.LENGTH_SHORT).show();
                load(host, window, session, inspection);
            } else {
                window.setMessage(host.getString(result == AudioOfflineCache.ClearResult.BUSY
                        ? R.string.audio_storage_busy : R.string.audio_storage_clear_failed));
                window.getButton(AlertDialog.BUTTON_POSITIVE).setEnabled(true);
                window.getButton(AlertDialog.BUTTON_NEUTRAL).setEnabled(true);
            }
        }
    }

    /** A slow disk scan must not keep a closed Activity or dialog alive. */
    private static final class InspectionCallback implements AudioCacheStorageStats.Callback {
        private final WeakReference<Activity> activity;
        private final WeakReference<AlertDialog> dialog;
        private final long session;
        private final AtomicInteger inspection;
        private final int generation;
        InspectionCallback(Activity activity, AlertDialog dialog, long session, AtomicInteger inspection, int generation) {
            this.activity = new WeakReference<>(activity);
            this.dialog = new WeakReference<>(dialog);
            this.session = session;
            this.inspection = inspection;
            this.generation = generation;
        }
        @Override public void completed(AudioCacheStorageStats.Result result) {
            Activity host = activity.get();
            AlertDialog window = dialog.get();
            if (host == null || window == null || !current(host, window, session)
                    || result.sessionChanged || generation != inspection.get()) return;
            String text = host.getString(R.string.audio_storage_usage, result.tracks,
                    Formatter.formatFileSize(host, result.bytes),
                    Formatter.formatFileSize(host, AudioCacheStorageStats.LIMIT));
            if (result.incomplete) text += "\n" + host.getString(R.string.audio_storage_incomplete);
            window.setMessage(text);
            window.getButton(AlertDialog.BUTTON_POSITIVE).setEnabled(true);
            window.getButton(AlertDialog.BUTTON_NEUTRAL).setEnabled(true);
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
