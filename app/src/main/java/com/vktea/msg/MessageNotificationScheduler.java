package com.vktea.msg;

import android.Manifest;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.job.JobInfo;
import android.app.job.JobScheduler;
import android.content.ComponentName;
import android.content.Context;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.os.Build;

import androidx.core.content.ContextCompat;

import com.vktea.auth.Session;

import java.util.concurrent.TimeUnit;

/** Opt-in periodic snapshots; the system may delay or suspend background jobs. */
public final class MessageNotificationScheduler {
    static final String PREFS = "message_notification_state";
    static final String ENABLED = "enabled", ACCOUNT = "account", BASELINE = "baseline", READY = "ready";
    static final String CHANNEL = "new_messages";
    static final String TAG = "new_messages";
    static final int NOTIFICATION_ID = 0x564b4d;
    static final int JOB_ID = 0x564b4d;
    private MessageNotificationScheduler() { }

    static SharedPreferences prefs(Context context) {
        return context.getApplicationContext().getSharedPreferences(PREFS, Context.MODE_PRIVATE);
    }

    public static boolean isEnabled(Context context) { return prefs(context).getBoolean(ENABLED, false); }

    public static void enable(Context context) {
        synchronized (Session.class) {
            Session.Snapshot session = Session.snapshot(context);
            if (!valid(session) || !canNotify(context)) return;
            ensureChannel(context);
            if (!canNotify(context)) return;
            JobScheduler scheduler = (JobScheduler) context.getSystemService(Context.JOB_SCHEDULER_SERVICE);
            if (scheduler == null || !schedule(context, scheduler)) return;
            if (!prefs(context).edit().putBoolean(ENABLED, true).remove(ACCOUNT)
                    .remove(BASELINE).remove(READY).commit()) {
                scheduler.cancel(JOB_ID);
                prefs(context).edit().putBoolean(ENABLED, false).apply();
            }
        }
    }

    public static void disable(Context context) {
        synchronized (Session.class) {
            prefs(context).edit().remove(ENABLED).remove(ACCOUNT).remove(BASELINE).remove(READY).commit();
            cancelJobAndNotice(context);
        }
    }

    /** Called under Session's lock for logout, login, and credential replacement. */
    public static void sessionChanged(Context context) {
        synchronized (Session.class) {
            if (!isEnabled(context)) return;
            boolean cleared = clearBaseline(context);
            cancelJobAndNotice(context);
            if (!cleared) {
                prefs(context).edit().putBoolean(ENABLED, false).apply();
                return;
            }
            JobScheduler scheduler = (JobScheduler) context.getSystemService(Context.JOB_SCHEDULER_SERVICE);
            if (valid(Session.snapshot(context)) && (scheduler == null || !schedule(context, scheduler))) {
                prefs(context).edit().putBoolean(ENABLED, false).apply();
            }
        }
    }

    static boolean clearBaseline(Context context) {
        return prefs(context).edit().remove(ACCOUNT).remove(BASELINE).remove(READY).commit();
    }

    private static boolean schedule(Context context, JobScheduler scheduler) {
        try {
            JobInfo job = new JobInfo.Builder(JOB_ID, new ComponentName(context, MessageNotificationJobService.class))
                    .setRequiredNetworkType(JobInfo.NETWORK_TYPE_ANY)
                    .setPeriodic(TimeUnit.MINUTES.toMillis(15)).setPersisted(true).build();
            return scheduler.schedule(job) == JobScheduler.RESULT_SUCCESS;
        } catch (RuntimeException ignored) { return false; }
    }

    static void cancelJobAndNotice(Context context) {
        JobScheduler scheduler = (JobScheduler) context.getSystemService(Context.JOB_SCHEDULER_SERVICE);
        if (scheduler != null) try { scheduler.cancel(JOB_ID); } catch (RuntimeException ignored) { }
        NotificationManager manager = (NotificationManager) context.getSystemService(Context.NOTIFICATION_SERVICE);
        if (manager != null) try { manager.cancel(TAG, NOTIFICATION_ID); } catch (RuntimeException ignored) { }
    }

    static boolean valid(Session.Snapshot session) {
        return session != null && session.userId != null && !session.userId.isEmpty()
                && session.token != null && !session.token.isEmpty();
    }

    static boolean sameSession(Session.Snapshot a, Session.Snapshot b) {
        return valid(a) && valid(b) && a.generation == b.generation
                && java.util.Objects.equals(a.userId, b.userId)
                && java.util.Objects.equals(a.token, b.token)
                && java.util.Objects.equals(a.secret, b.secret);
    }

    static boolean canNotify(Context context) {
        if (Build.VERSION.SDK_INT >= 33 && ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS)
                != PackageManager.PERMISSION_GRANTED) return false;
        NotificationManager manager = (NotificationManager) context.getSystemService(Context.NOTIFICATION_SERVICE);
        if (manager == null || !manager.areNotificationsEnabled()) return false;
        if (Build.VERSION.SDK_INT >= 26) {
            NotificationChannel channel = manager.getNotificationChannel(CHANNEL);
            if (channel != null && channel.getImportance() == NotificationManager.IMPORTANCE_NONE) return false;
        }
        return true;
    }

    public static boolean canPostNotifications(Context context) { return canNotify(context); }

    static void ensureChannel(Context context) {
        if (Build.VERSION.SDK_INT >= 26) {
            NotificationManager manager = (NotificationManager) context.getSystemService(Context.NOTIFICATION_SERVICE);
            if (manager != null) manager.createNotificationChannel(new NotificationChannel(CHANNEL,
                    "Новые сообщения", NotificationManager.IMPORTANCE_DEFAULT));
        }
    }
}
