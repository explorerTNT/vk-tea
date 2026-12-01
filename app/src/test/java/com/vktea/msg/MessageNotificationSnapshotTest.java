package com.vktea.msg;

import static org.junit.Assert.*;

import org.json.JSONArray;
import org.json.JSONObject;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;

@RunWith(RobolectricTestRunner.class)
@Config(sdk = 28)
public class MessageNotificationSnapshotTest {
    private static final String ACCOUNT = "synthetic-account-fingerprint";

    @Test public void initialSnapshotAndAccountSwitchAreSilentButAdvanceAcrossAllMessages() throws Exception {
        JSONObject root = response(row(22, 7, 1, 0), row(28, 8, 0, 0), row(31, 9, 4, 1));
        MessageNotificationSnapshot.Result initial = MessageNotificationSnapshot.evaluate(ACCOUNT, null, root);
        assertTrue(initial.notifications.isEmpty());
        assertEquals(31, initial.state.maxMessageId);
        MessageNotificationSnapshot.Result changed = MessageNotificationSnapshot.evaluate("other-synthetic", initial.state, root);
        assertTrue(changed.notifications.isEmpty());
        assertEquals(31, changed.state.maxMessageId);
    }

    @Test public void onlyNewIncomingUnreadMessagesAreDeliveredAndRetriesDeduplicate() throws Exception {
        MessageNotificationSnapshot.State baseline = new MessageNotificationSnapshot.State(ACCOUNT, 50);
        JSONObject root = response(row(49, 5, 1, 0), row(51, 6, 2, false),
                row(52, 7, 0, 0), row(53, 8, 1, true));
        MessageNotificationSnapshot.Result result = MessageNotificationSnapshot.evaluate(ACCOUNT, baseline, root);
        assertEquals(53, result.state.maxMessageId);
        assertEquals(1, result.notifications.size());
        assertEquals(51, result.notifications.get(0).messageId);
        assertEquals(6, result.notifications.get(0).peerId);
        assertTrue(MessageNotificationSnapshot.evaluate(ACCOUNT, result.state, root).notifications.isEmpty());
    }

    @Test public void newAccountCannotInheritOldCursorsAndEmptyBaselineIsValid() throws Exception {
        MessageNotificationSnapshot.Result empty = MessageNotificationSnapshot.evaluate(ACCOUNT, null, response());
        assertEquals(0, empty.state.maxMessageId);
        MessageNotificationSnapshot.Result first = MessageNotificationSnapshot.evaluate(ACCOUNT, empty.state, response(row(3, -7, 1, 0)));
        assertEquals(1, first.notifications.size());
        assertEquals(-7, first.notifications.get(0).peerId);
        assertTrue(MessageNotificationSnapshot.evaluate("other", first.state, response(row(4, 8, 1, 0))).notifications.isEmpty());
    }

    @Test public void duplicatePeerAndMessageRowsProduceAtMostOneLatestNotification() throws Exception {
        MessageNotificationSnapshot.State state = new MessageNotificationSnapshot.State(ACCOUNT, 2);
        JSONObject root = response(row(5, 99, 1, 0), row(5, 99, 1, 0), row(8, 99, 2, 0));
        MessageNotificationSnapshot.Result result = MessageNotificationSnapshot.evaluate(ACCOUNT, state, root);
        assertEquals(1, result.notifications.size());
        assertEquals(8, result.notifications.get(0).messageId);
        assertThrows(IllegalArgumentException.class, () -> MessageNotificationSnapshot.evaluate(ACCOUNT, state,
                response(row(5, 7, 1, 0), row(5, 8, 1, 0))));
    }

    @Test public void incompleteOrMalformedSnapshotsNeverYieldAReplacementState() throws Exception {
        MessageNotificationSnapshot.State state = new MessageNotificationSnapshot.State(ACCOUNT, 12);
        JSONObject partial = response(row(13, 4, 1, 0));
        partial.getJSONObject("response").put("count", 2);
        assertThrows(IllegalArgumentException.class, () -> MessageNotificationSnapshot.evaluate(ACCOUNT, state, partial));
        assertThrows(IllegalArgumentException.class, () -> MessageNotificationSnapshot.evaluate(ACCOUNT, state, new JSONObject("{\"response\":{}}")));
        JSONObject missingOut = row(13, 4, 1, 0); missingOut.getJSONObject("last_message").remove("out");
        assertThrows(IllegalArgumentException.class, () -> MessageNotificationSnapshot.evaluate(ACCOUNT, state, response(missingOut)));
        assertThrows(IllegalArgumentException.class, () -> MessageNotificationSnapshot.evaluate(ACCOUNT, state, response(row(13, 4, 1, "0"))));
        assertThrows(IllegalArgumentException.class, () -> MessageNotificationSnapshot.evaluate(ACCOUNT, state, response(row(0, 4, 1, 0))));
        JSONObject mismatch = row(13, 4, 1, 0); mismatch.getJSONObject("last_message").put("peer_id", 5);
        assertThrows(IllegalArgumentException.class, () -> MessageNotificationSnapshot.evaluate(ACCOUNT, state, response(mismatch)));
        assertEquals(12, state.maxMessageId);
    }

    @Test public void permitsOnlyFullWindowWhenTotalExceedsPage() throws Exception {
        JSONArray rows = new JSONArray();
        for (int i = 1; i <= 100; i++) rows.put(row(i, i, 0, 0));
        JSONObject data = new JSONObject().put("count", 101).put("items", rows);
        MessageNotificationSnapshot.Result result = MessageNotificationSnapshot.evaluate(ACCOUNT, null,
                new JSONObject().put("response", data));
        assertEquals(100, result.state.maxMessageId);
        rows.remove(99);
        assertThrows(IllegalArgumentException.class, () -> MessageNotificationSnapshot.evaluate(ACCOUNT, null,
                new JSONObject().put("response", data)));
    }

    @Test public void optionalUnreadAndMissingMessageStillAdvanceBaselineWithoutNotifying() throws Exception {
        MessageNotificationSnapshot.State state = new MessageNotificationSnapshot.State(ACCOUNT, 10);
        JSONObject noUnread = row(15, 7, 0, 0);
        noUnread.getJSONObject("conversation").remove("unread_count");
        JSONObject noMessage = new JSONObject().put("conversation", new JSONObject()
                .put("peer", new JSONObject().put("id", 8)).put("last_message_id", 20));
        JSONObject emptyConversation = new JSONObject().put("conversation", new JSONObject()
                .put("peer", new JSONObject().put("id", 9)).put("last_message_id", 0));
        MessageNotificationSnapshot.Result result = MessageNotificationSnapshot.evaluate(ACCOUNT, state,
                response(noUnread, noMessage, emptyConversation));
        assertEquals(20, result.state.maxMessageId);
        assertTrue(result.notifications.isEmpty());
        noMessage.getJSONObject("conversation").remove("last_message_id");
        assertThrows(IllegalArgumentException.class, () -> MessageNotificationSnapshot.evaluate(ACCOUNT, state,
                response(noMessage)));
    }

    @Test public void incomingMessageAtOrBelowReadCursorDoesNotNotifyDespiteUnreadCount() throws Exception {
        MessageNotificationSnapshot.State state = new MessageNotificationSnapshot.State(ACCOUNT, 10);
        JSONObject read = row(15, 7, 1, 0);
        read.getJSONObject("conversation").put("in_read", 15);
        MessageNotificationSnapshot.Result result = MessageNotificationSnapshot.evaluate(ACCOUNT, state, response(read));
        assertTrue(result.notifications.isEmpty());
        assertEquals(15, result.state.maxMessageId);
    }

    private static JSONObject row(long id, long peer, long unread, Object out) throws Exception {
        return new JSONObject().put("conversation", new JSONObject().put("peer", new JSONObject().put("id", peer))
                        .put("unread_count", unread))
                .put("last_message", new JSONObject().put("id", id).put("peer_id", peer).put("out", out));
    }
    private static JSONObject response(JSONObject... rows) throws Exception {
        JSONArray items = new JSONArray();
        for (JSONObject row : rows) items.put(row);
        return new JSONObject().put("response", new JSONObject().put("count", rows.length).put("items", items));
    }
}
