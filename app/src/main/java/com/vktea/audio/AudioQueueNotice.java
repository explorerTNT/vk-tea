package com.vktea.audio;

import android.content.Context;
import android.content.SharedPreferences;

import androidx.annotation.Nullable;

/** Small one-shot queue warning, scoped to the account that produced it. */
public final class AudioQueueNotice {
    private static final String PREFS = "audio_queue_notice";
    private AudioQueueNotice() {}

    public static final class Notice {
        public final int excluded, unavailable;
        public final boolean localFileError, failed;
        private Notice(int excluded, int unavailable, boolean localFileError, boolean failed) {
            this.excluded = excluded;
            this.unavailable = unavailable;
            this.localFileError = localFileError;
            this.failed = failed;
        }
    }

    static synchronized void record(Context context, @Nullable String account,
                                    int excluded, int unavailable, boolean localFileError, boolean failed) {
        if (account == null || account.isEmpty()
                || (excluded <= 0 && unavailable <= 0 && !localFileError && !failed)) return;
        SharedPreferences p = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
        boolean same = account.equals(p.getString("account", null));
        int oldExcluded = same ? p.getInt("excluded", 0) : 0;
        int oldUnavailable = same ? p.getInt("unavailable", 0) : 0;
        boolean oldError = same && p.getBoolean("local_file_error", false);
        boolean oldFailed = same && p.getBoolean("failed", false);
        p.edit().clear().putString("account", account)
                .putInt("excluded", Math.max(oldExcluded, excluded))
                .putInt("unavailable", Math.max(oldUnavailable, unavailable))
                .putBoolean("local_file_error", oldError || localFileError)
                .putBoolean("failed", oldFailed || failed).commit();
    }

    /** Returns and consumes only the active account's warning; discards a previous account's. */
    @Nullable public static synchronized Notice consume(Context context, @Nullable String account) {
        if (account == null || account.isEmpty()) return null;
        SharedPreferences p = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
        String owner = p.getString("account", null);
        if (owner == null) return null;
        Notice notice = account.equals(owner)
                ? new Notice(p.getInt("excluded", 0), p.getInt("unavailable", 0),
                p.getBoolean("local_file_error", false), p.getBoolean("failed", false)) : null;
        if (!p.edit().clear().commit()) return null;
        return notice;
    }
}
