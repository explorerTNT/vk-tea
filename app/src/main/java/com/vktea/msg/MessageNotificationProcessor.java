package com.vktea.msg;

import android.content.Context;
import android.content.SharedPreferences;

import com.vktea.auth.Session;

import org.json.JSONObject;

import java.util.function.BooleanSupplier;
import java.util.function.IntConsumer;

/** Commits the high-water mark before publishing; uncertain snapshots never advance it. */
final class MessageNotificationProcessor {
    private MessageNotificationProcessor() { }

    static void apply(Context context, Session.Snapshot captured, JSONObject response,
                      BooleanSupplier stillRunning, BooleanSupplier permitted, IntConsumer publish) {
        synchronized (Session.class) {
            if (!stillRunning.getAsBoolean() || !MessageNotificationScheduler.isEnabled(context)
                    || !MessageNotificationScheduler.sameSession(captured, Session.snapshot(context))) return;
            SharedPreferences prefs = MessageNotificationScheduler.prefs(context);
            if (!permitted.getAsBoolean()) {
                if (!MessageNotificationScheduler.clearBaseline(context)) MessageNotificationScheduler.disable(context);
                return;
            }
            String fingerprint = Session.audioAccountHash(captured.userId);
            MessageNotificationSnapshot.State previous = null;
            if (prefs.getBoolean(MessageNotificationScheduler.READY, false)) {
                String account = prefs.getString(MessageNotificationScheduler.ACCOUNT, "");
                long baseline = prefs.getLong(MessageNotificationScheduler.BASELINE, -1);
                if (!account.isEmpty() && baseline >= 0) previous = new MessageNotificationSnapshot.State(account, baseline);
            }
            final MessageNotificationSnapshot.Result result;
            try { result = MessageNotificationSnapshot.evaluate(fingerprint, previous, response); }
            catch (RuntimeException invalid) { return; }
            boolean saved = prefs.edit().putString(MessageNotificationScheduler.ACCOUNT, result.state.accountFingerprint)
                    .putLong(MessageNotificationScheduler.BASELINE, result.state.maxMessageId)
                    .putBoolean(MessageNotificationScheduler.READY, true).commit();
            if (!saved || result.notifications.isEmpty() || !stillRunning.getAsBoolean()
                    || !MessageNotificationScheduler.sameSession(captured, Session.snapshot(context))
                    || !permitted.getAsBoolean()) return;
            publish.accept(result.notifications.size());
        }
    }
}
