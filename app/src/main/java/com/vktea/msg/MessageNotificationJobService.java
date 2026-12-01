package com.vktea.msg;

import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.job.JobParameters;
import android.app.job.JobService;
import android.content.Context;
import android.content.Intent;

import androidx.core.app.NotificationCompat;

import com.vktea.MainActivity;
import com.vktea.R;
import com.vktea.auth.Session;

import org.json.JSONObject;

/** A bounded conversation snapshot, not a persistent LongPoll or a real-time push service. */
public final class MessageNotificationJobService extends JobService {
    private Run current;
    private final android.os.Handler main = new android.os.Handler(android.os.Looper.getMainLooper());

    @Override public boolean onStartJob(JobParameters params) {
        final Session.Snapshot session = Session.snapshot(this);
        final Run run = new Run(params);
        synchronized (Session.class) {
            if (!MessageNotificationScheduler.isEnabled(this)
                    || !MessageNotificationScheduler.sameSession(session, Session.snapshot(this))) return false;
            if (!MessageNotificationScheduler.canNotify(this)) {
                if (!MessageNotificationScheduler.clearBaseline(this)) MessageNotificationScheduler.disable(this);
                return false;
            }
            current = run;
            run.call = new MessageNotificationTransport().fetch(session, new MessageNotificationTransport.Result() {
                @Override public void success(JSONObject response) { main.post(() -> {
                    if (!isCurrent(run)) return;
                    MessageNotificationProcessor.apply(MessageNotificationJobService.this, session, response,
                            () -> isCurrent(run), () -> MessageNotificationScheduler.canNotify(MessageNotificationJobService.this),
                            MessageNotificationJobService.this::publish);
                    finish(run);
                }); }
                @Override public void failure() { main.post(() -> finish(run)); }
            });
        }
        return true;
    }

    @Override public boolean onStopJob(JobParameters params) {
        if (current != null && current.params.getJobId() == params.getJobId()) {
            current.stopped = true;
            if (current.call != null) current.call.cancel();
            current = null;
        }
        // The next periodic run is sufficient; do not hot-loop on API errors or auth failures.
        return false;
    }

    @Override public void onDestroy() {
        if (current != null) {
            current.stopped = true;
            if (current.call != null) current.call.cancel();
            current = null;
        }
        super.onDestroy();
    }

    private boolean isCurrent(Run run) { return current == run && !run.stopped; }
    private void finish(Run run) {
        if (!isCurrent(run)) return;
        current = null;
        jobFinished(run.params, false);
    }

    private void publish(int count) {
        MessageNotificationScheduler.ensureChannel(this);
        if (!MessageNotificationScheduler.canNotify(this)) return;
        Intent open = new Intent(this, MainActivity.class).setAction(MainActivity.ACTION_OPEN_MESSAGES)
                .addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP | Intent.FLAG_ACTIVITY_SINGLE_TOP);
        PendingIntent pending = PendingIntent.getActivity(this, 0, open,
                PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
        NotificationManager manager = (NotificationManager) getSystemService(Context.NOTIFICATION_SERVICE);
        if (manager == null) return;
        try {
            manager.notify(MessageNotificationScheduler.TAG, MessageNotificationScheduler.NOTIFICATION_ID,
                    new NotificationCompat.Builder(this, MessageNotificationScheduler.CHANNEL)
                            .setSmallIcon(R.drawable.ic_menu_messages)
                            .setContentTitle(getString(R.string.message_notifications_title))
                            .setContentText(getString(R.string.message_notifications_text))
                            .setNumber(count).setVisibility(NotificationCompat.VISIBILITY_PRIVATE)
                            .setAutoCancel(true).setContentIntent(pending).build());
        } catch (SecurityException ignored) { /* Permission can be revoked while the job runs. */ }
    }

    private static final class Run {
        final JobParameters params;
        okhttp3.Call call;
        boolean stopped;
        Run(JobParameters params) { this.params = params; }
    }
}
