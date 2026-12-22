package com.vktea.msg;

import static org.junit.Assert.*;

import android.content.Context;

import com.vktea.auth.Session;

import org.json.JSONArray;
import org.json.JSONObject;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.annotation.Config;

import java.util.concurrent.atomic.AtomicInteger;

@RunWith(RobolectricTestRunner.class)
@Config(sdk = 28)
public class MessageNotificationProcessorTest {
    private Context context;
    private final AtomicInteger published = new AtomicInteger();

    @Before public void setup() {
        context = RuntimeEnvironment.getApplication();
        MessageNotificationScheduler.prefs(context).edit().clear().commit();
        Session.save(context, "synthetic-token", "91", "synthetic-secret");
        MessageNotificationScheduler.prefs(context).edit().putBoolean(MessageNotificationScheduler.ENABLED, true).commit();
    }

    @Test public void initialHistoryIsSilentAndNewUnreadIsCommittedBeforeSingleDelivery() throws Exception {
        Session.Snapshot session = Session.snapshot(context);
        apply(session, response(10, true), true, true);
        assertEquals(0, published.get());
        MessageNotificationProcessor.apply(context, session, response(11, true), () -> true, () -> true, count -> {
            assertEquals(11, MessageNotificationScheduler.prefs(context).getLong(MessageNotificationScheduler.BASELINE, -1));
            published.addAndGet(count);
        });
        assertEquals(1, published.get());
        apply(session, response(11, true), true, true);
        assertEquals(1, published.get());
    }

    @Test public void sessionSwitchStoppedJobAndDisabledSettingCannotPublishOrAdvance() throws Exception {
        Session.Snapshot old = Session.snapshot(context);
        apply(old, response(10, true), true, true);
        apply(old, response(11, true), false, true);
        assertEquals(10, MessageNotificationScheduler.prefs(context).getLong(MessageNotificationScheduler.BASELINE, -1));
        Session.save(context, "new-synthetic-token", "92", "synthetic-secret");
        apply(old, response(12, true), true, true);
        assertEquals(0, published.get());
        assertFalse(MessageNotificationScheduler.prefs(context).getBoolean(MessageNotificationScheduler.READY, false));
        Session.Snapshot current = Session.snapshot(context);
        apply(current, response(13, true), true, true);
        assertEquals(0, published.get());
        MessageNotificationScheduler.prefs(context).edit().putBoolean(MessageNotificationScheduler.ENABLED, false).commit();
        apply(current, response(14, true), true, true);
        assertEquals(0, published.get());
        assertEquals(13, MessageNotificationScheduler.prefs(context).getLong(MessageNotificationScheduler.BASELINE, -1));
    }

    @Test public void blockedNotificationsAndMalformedDataRequireFreshBaseline() throws Exception {
        Session.Snapshot session = Session.snapshot(context);
        apply(session, response(10, true), true, true);
        apply(session, response(11, true), true, false);
        assertFalse(MessageNotificationScheduler.prefs(context).getBoolean(MessageNotificationScheduler.READY, false));
        apply(session, new JSONObject("{\"response\":{}}"), true, true);
        assertFalse(MessageNotificationScheduler.prefs(context).getBoolean(MessageNotificationScheduler.READY, false));
        apply(session, response(12, true), true, true);
        assertEquals(0, published.get());
    }

    private void apply(Session.Snapshot session, JSONObject root, boolean active, boolean permitted) {
        MessageNotificationProcessor.apply(context, session, root, () -> active, () -> permitted, published::addAndGet);
    }

    private static JSONObject response(long id, boolean unread) throws Exception {
        JSONObject conversation = new JSONObject().put("peer", new JSONObject().put("id", 7))
                .put("unread_count", unread ? 1 : 0);
        JSONObject message = new JSONObject().put("id", id).put("peer_id", 7).put("out", 0);
        return new JSONObject().put("response", new JSONObject().put("count", 1)
                .put("items", new JSONArray().put(new JSONObject().put("conversation", conversation).put("last_message", message))));
    }
}
