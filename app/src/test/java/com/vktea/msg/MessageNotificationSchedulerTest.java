package com.vktea.msg;

import static org.junit.Assert.*;
import static org.robolectric.Shadows.shadowOf;

import android.Manifest;
import android.app.job.JobInfo;
import android.app.job.JobScheduler;
import android.content.Context;

import com.vktea.auth.Session;

import org.json.JSONArray;
import org.json.JSONObject;
import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.annotation.Config;
import org.robolectric.annotation.LooperMode;

import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

/** Local scheduler and synthetic responses only; never opens a VK account or network. */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 28)
@LooperMode(LooperMode.Mode.PAUSED)
public class MessageNotificationSchedulerTest {
    private Context context;
    private JobScheduler jobs;

    @Before public void setup() {
        context = RuntimeEnvironment.getApplication();
        jobs = (JobScheduler) context.getSystemService(Context.JOB_SCHEDULER_SERVICE);
        MessageNotificationScheduler.disable(context);
        context.getSharedPreferences("session", Context.MODE_PRIVATE).edit().clear().commit();
        Session.save(context, "synthetic-token", "41", "synthetic-secret");
    }

    @After public void cleanup() {
        MessageNotificationScheduler.disable(context);
        context.getSharedPreferences("session", Context.MODE_PRIVATE).edit().clear().commit();
    }

    @Test public void optInSchedulesPersistedPeriodicNetworkJobAndDisableCancelsIt() {
        assertFalse(MessageNotificationScheduler.isEnabled(context));
        assertNull(jobs.getPendingJob(MessageNotificationScheduler.JOB_ID));
        MessageNotificationScheduler.enable(context);
        assertTrue(MessageNotificationScheduler.isEnabled(context));
        JobInfo job = jobs.getPendingJob(MessageNotificationScheduler.JOB_ID);
        assertNotNull(job);
        assertTrue(job.isPeriodic());
        assertTrue(job.isPersisted());
        assertEquals(TimeUnit.MINUTES.toMillis(15), job.getIntervalMillis());
        assertEquals(JobInfo.NETWORK_TYPE_ANY, job.getNetworkType());
        assertEquals(MessageNotificationJobService.class.getName(), job.getService().getClassName());
        MessageNotificationScheduler.disable(context);
        assertFalse(MessageNotificationScheduler.isEnabled(context));
        assertNull(jobs.getPendingJob(MessageNotificationScheduler.JOB_ID));
        assertFalse(MessageNotificationScheduler.prefs(context).contains(MessageNotificationScheduler.BASELINE));
    }

    @Test public void logoutCancelsJobAndNextSessionStartsWithSilentBaseline() throws Exception {
        MessageNotificationScheduler.enable(context);
        assertNotNull(jobs.getPendingJob(MessageNotificationScheduler.JOB_ID));
        Session.Snapshot old = Session.snapshot(context);
        AtomicInteger delivered = new AtomicInteger();
        MessageNotificationProcessor.apply(context, old, response(10), () -> true, () -> true, delivered::addAndGet);
        MessageNotificationProcessor.apply(context, old, response(11), () -> true, () -> true, delivered::addAndGet);
        assertEquals(1, delivered.get());
        Session.clear(context);
        assertNull(jobs.getPendingJob(MessageNotificationScheduler.JOB_ID));
        assertFalse(MessageNotificationScheduler.prefs(context).getBoolean(MessageNotificationScheduler.READY, false));
        assertFalse(MessageNotificationScheduler.prefs(context).contains(MessageNotificationScheduler.BASELINE));

        Session.save(context, "other-synthetic-token", "42", "other-synthetic-secret");
        assertNotNull(jobs.getPendingJob(MessageNotificationScheduler.JOB_ID));
        Session.Snapshot current = Session.snapshot(context);
        MessageNotificationProcessor.apply(context, current, response(100), () -> true, () -> true, delivered::addAndGet);
        assertEquals("First snapshot after a session change is silent", 1, delivered.get());
        assertEquals(100, MessageNotificationScheduler.prefs(context).getLong(MessageNotificationScheduler.BASELINE, -1));
        MessageNotificationProcessor.apply(context, old, response(101), () -> true, () -> true, delivered::addAndGet);
        assertEquals("Stale session cannot publish", 1, delivered.get());
    }

    @Test @Config(sdk = 33)
    public void missingAndroidNotificationPermissionCannotEnableOrSchedule() {
        shadowOf(RuntimeEnvironment.getApplication()).denyPermissions(Manifest.permission.POST_NOTIFICATIONS);
        MessageNotificationScheduler.enable(context);
        assertFalse(MessageNotificationScheduler.isEnabled(context));
        assertNull(jobs.getPendingJob(MessageNotificationScheduler.JOB_ID));
    }

    private static JSONObject response(long id) throws Exception {
        JSONObject conversation = new JSONObject().put("peer", new JSONObject().put("id", 7))
                .put("unread_count", 1);
        JSONObject message = new JSONObject().put("id", id).put("peer_id", 7).put("out", 0);
        return new JSONObject().put("response", new JSONObject().put("count", 1)
                .put("items", new JSONArray().put(new JSONObject().put("conversation", conversation)
                        .put("last_message", message))));
    }
}
