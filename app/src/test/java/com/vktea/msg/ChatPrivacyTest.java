package com.vktea.msg;

import static org.junit.Assert.*;
import static org.robolectric.Shadows.shadowOf;

import android.content.Context;
import android.content.Intent;
import android.os.Looper;
import android.view.View;
import android.widget.EditText;
import android.widget.FrameLayout;
import androidx.recyclerview.widget.RecyclerView;
import androidx.recyclerview.widget.LinearLayoutManager;
import androidx.appcompat.app.AlertDialog;
import org.robolectric.shadows.ShadowDialog;
import com.vktea.R;
import com.vktea.api.VKApi;
import org.json.JSONObject;
import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.Robolectric;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.android.controller.ActivityController;
import org.robolectric.annotation.Config;
import org.robolectric.annotation.Implementation;
import org.robolectric.annotation.Implements;
import org.robolectric.annotation.LooperMode;
import java.util.ArrayList;
import java.util.List;
import java.time.Duration;

@RunWith(RobolectricTestRunner.class)
@Config(sdk = 28, shadows = ChatPrivacyTest.FakeApi.class)
@LooperMode(LooperMode.Mode.PAUSED)
public class ChatPrivacyTest {
    private Context context;
    private ActivityController<FakeChat> controller;

    @Before public void setup() {
        context = RuntimeEnvironment.getApplication();
        context.getSharedPreferences("settings", Context.MODE_PRIVATE).edit().clear().commit();
        context.getSharedPreferences("chat_read_receipt_overrides", Context.MODE_PRIVATE).edit().clear().commit();
        context.getSharedPreferences("chat_typing_overrides", Context.MODE_PRIVATE).edit().clear().commit();
        context.getSharedPreferences("session", Context.MODE_PRIVATE).edit()
                .putString("access_token", "synthetic-token").putString("user_id", "101").commit();
        FakeApi.methods.clear();
        FakeApi.parameters.clear();
        FakeApi.guards.clear();
        FakeApi.defer = false;
        FakeApi.returnCursor = true;
        FakeApi.cursor = 0;
    }

    @After public void cleanup() {
        if (controller != null) controller.close();
        context.getSharedPreferences("settings", Context.MODE_PRIVATE).edit().clear().commit();
        context.getSharedPreferences("chat_read_receipt_overrides", Context.MODE_PRIVATE).edit().clear().commit();
        context.getSharedPreferences("session", Context.MODE_PRIVATE).edit().clear().commit();
    }

    private FakeChat open() {
        Intent intent = new Intent(context, FakeChat.class).putExtra(ChatActivity.EXTRA_PEER_ID, 42L);
        controller = Robolectric.buildActivity(FakeChat.class, intent).setup().visible();
        controller.get().onWindowFocusChanged(true);
        return controller.get();
    }

    private void layoutMessages() {
        View root = controller.get().getWindow().getDecorView();
        android.util.DisplayMetrics metrics = context.getResources().getDisplayMetrics();
        int width = metrics.widthPixels, height = metrics.heightPixels;
        root.measure(View.MeasureSpec.makeMeasureSpec(width, View.MeasureSpec.EXACTLY),
                View.MeasureSpec.makeMeasureSpec(height, View.MeasureSpec.EXACTLY));
        root.layout(0, 0, width, height);
        shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(2500));
        View list = controller.get().findViewById(R.id.chat_list);
        list.getViewTreeObserver().dispatchOnPreDraw();
        shadowOf(Looper.getMainLooper()).idle();
    }

    private void showIncoming(FakeChat chat, int id) throws Exception {
        chat.history.success(new JSONObject("{response:{items:[{id:" + id + ",from_id:42,text:'Synthetic'}]}}"));
        layoutMessages();
    }

    @Test public void defaultReadWaitsForAnIncomingMessageToBecomeVisible() throws Exception {
        assertFalse(ChatPrivacyPreferences.hideReadReceipts(context));
        FakeChat chat = open();
        assertEquals(0, count("messages.markAsRead"));
        showIncoming(chat, 1);
        assertEquals(1, count("messages.markAsRead"));
        assertTrue(FakeApi.parameters.contains("message_ids=1&peer_id=42"));
    }

    @Test public void failedHistoryAndOutgoingOnlyNeverMarkConversationRead() throws Exception {
        FakeChat chat = open();
        chat.history.error(new Exception("synthetic"));
        layoutMessages();
        assertEquals(0, count("messages.markAsRead"));
        chat.onLiveMessagesChanged();
        chat.history.success(new JSONObject("{response:{items:[{id:6,out:1,text:'Synthetic'}]}}"));
        layoutMessages();
        assertEquals(0, count("messages.markAsRead"));
    }

    @Test public void unknownReadCursorDoesNotSendAnyMark() throws Exception {
        FakeApi.returnCursor = false;
        FakeChat chat = open();
        showIncoming(chat, 5);
        assertEquals(0, count("messages.markAsRead"));
    }

    @Test public void onlyIncomingIdsAfterReadCursorAreSentAndNotRepeated() throws Exception {
        FakeApi.cursor = 4;
        FakeChat chat = open();
        chat.history.success(new JSONObject("{response:{items:[{id:5,from_id:42,text:'New'},"
                + "{id:4,from_id:42,text:'Already read'},{id:3,from_id:42,text:'Older'}]}}"));
        layoutMessages();
        assertEquals(1, count("messages.markAsRead"));
        assertTrue(FakeApi.parameters.contains("message_ids=5&peer_id=42"));
        layoutMessages();
        assertEquals(1, count("messages.markAsRead"));
    }

    @Test public void windowWithoutFocusDoesNotMarkUntilVisibleAgain() throws Exception {
        FakeChat chat = open();
        chat.focused = false;
        chat.onWindowFocusChanged(false);
        showIncoming(chat, 7);
        assertEquals(0, count("messages.markAsRead"));
        chat.focused = true;
        chat.onWindowFocusChanged(true);
        layoutMessages();
        assertEquals(1, count("messages.markAsRead"));
    }

    @Test public void disablingReadAfterLayoutSuppressesStillQueuedNetworkDispatch() throws Exception {
        FakeApi.defer = true;
        FakeChat chat = open();
        showIncoming(chat, 8);
        assertEquals(1, FakeApi.guards.size());
        ChatPrivacyPreferences.setHideReadReceipts(context, true);
        assertFalse(FakeApi.guards.get(0).getAsBoolean());
        assertEquals(0, count("messages.markAsRead"));
    }

    @Test public void newMessageIsNotMarkedWhileScrolledAwayFromIt() throws Exception {
        FakeChat chat = open();
        chat.history.success(history(40));
        layoutMessages();
        RecyclerView list = chat.findViewById(R.id.chat_list);
        list.scrollToPosition(0);
        layoutMessages();
        LinearLayoutManager layout = (LinearLayoutManager) list.getLayoutManager();
        assertTrue("test must be scrolled away from bottom",
                layout.findLastVisibleItemPosition() < list.getAdapter().getItemCount() - 1);
        FakeApi.parameters.clear();
        chat.onLiveMessagesChanged();
        chat.history.success(history(41));
        layoutMessages();
        assertTrue("newest message must remain outside viewport",
                layout.findLastVisibleItemPosition() < list.getAdapter().getItemCount() - 1);
        for (String params : FakeApi.parameters) {
            assertFalse("new invisible message was marked", params.contains("41"));
        }
    }

    private static JSONObject history(int newest) throws Exception {
        org.json.JSONArray rows = new org.json.JSONArray();
        for (int id = newest; id >= 1; id--) rows.put(new JSONObject().put("id", id)
                .put("date", id).put("from_id", 42).put("text", "Synthetic " + id));
        return new JSONObject().put("response", new JSONObject().put("items", rows));
    }

    @Test public void hideReadBlocksOpenAndNewMessagesUntilDisabled() throws Exception {
        ChatPrivacyPreferences.setHideReadReceipts(context, true);
        FakeChat chat = open();
        assertEquals(0, count("messages.markAsRead"));
        chat.history.success(new JSONObject("{response:{items:[{id:1,from_id:42,text:'First'}]}}"));
        layoutMessages();
        chat.onLiveMessagesChanged();
        chat.history.success(new JSONObject("{response:{items:[{id:2,from_id:42,text:'Second'}]}}"));
        layoutMessages();
        assertEquals(0, count("messages.markAsRead"));
        ChatPrivacyPreferences.setHideReadReceipts(context, false);
        chat.onLiveMessagesChanged();
        chat.history.success(new JSONObject("{response:{items:[{id:3,from_id:42,text:'Third'}]}}"));
        layoutMessages();
        assertEquals(1, count("messages.markAsRead"));
    }

    @Test public void hiddenTypingSwitchStopsSendingTypingStatus() {
        ChatPrivacyPreferences.setHideTyping(context, true);
        FakeChat chat = open();
        ((EditText) chat.findViewById(R.id.chat_input)).setText("Synthetic text");
        shadowOf(Looper.getMainLooper()).idle();
        assertEquals(0, count("messages.setActivity"));
    }

    @Test public void preferencePersistsAcrossInstancesAndDefaultsOff() {
        ChatPrivacyPreferences.setHideReadReceipts(context, true);
        assertTrue(ChatPrivacyPreferences.hideReadReceipts(context.getApplicationContext()));
        ChatPrivacyPreferences.setHideReadReceipts(context, false);
        assertFalse(ChatPrivacyPreferences.hideReadReceipts(context));
    }

    @Test public void overridesInheritAndAreIsolatedByAccountAndConversation() {
        assertFalse(ChatPrivacyPreferences.hideReadReceipts(context, "101", 42));
        ChatPrivacyPreferences.setHideReadReceipts(context, true);
        assertTrue(ChatPrivacyPreferences.hideReadReceipts(context, "101", 42));
        ChatPrivacyPreferences.setReadMode(context, "101", 42, ChatPrivacyPreferences.ReadMode.SEND);
        assertFalse(ChatPrivacyPreferences.hideReadReceipts(context, "101", 42));
        assertTrue(ChatPrivacyPreferences.hideReadReceipts(context, "101", 43));
        assertTrue(ChatPrivacyPreferences.hideReadReceipts(context, "102", 42));
        ChatPrivacyPreferences.setReadMode(context, "101", 42, ChatPrivacyPreferences.ReadMode.HIDE);
        ChatPrivacyPreferences.setHideReadReceipts(context, false);
        assertTrue(ChatPrivacyPreferences.hideReadReceipts(context, "101", 42));
        ChatPrivacyPreferences.setReadMode(context, "101", 42, ChatPrivacyPreferences.ReadMode.INHERIT);
        assertFalse(ChatPrivacyPreferences.hideReadReceipts(context, "101", 42));
        ChatPrivacyPreferences.setReadMode(context, null, 42, ChatPrivacyPreferences.ReadMode.HIDE);
        assertFalse(ChatPrivacyPreferences.hideReadReceipts(context, null, 42));
    }

    @Test public void chatOverrideBlocksOnOpenWhileOtherChatUsesGlobalDefault() {
        ChatPrivacyPreferences.setReadMode(context, "101", 42, ChatPrivacyPreferences.ReadMode.HIDE);
        open();
        assertEquals(0, count("messages.markAsRead"));
        assertFalse(ChatPrivacyPreferences.hideReadReceipts(context, "101", 43));
    }

    @Test public void explicitSendOverridesGlobalHide() throws Exception {
        ChatPrivacyPreferences.setHideReadReceipts(context, true);
        ChatPrivacyPreferences.setReadMode(context, "101", 42, ChatPrivacyPreferences.ReadMode.SEND);
        FakeChat chat = open();
        showIncoming(chat, 1);
        assertEquals(1, count("messages.markAsRead"));
    }

    @Test public void longPressDialogSetsPrivacyBeforeChatOpensWithoutSendingRead() {
        ChatPrivacyPreferences.setHideReadReceipts(context, true);
        FakeChat chat = open();
        DialogsAdapter adapter = new DialogsAdapter();
        adapter.setPrivacyListener(item -> ChatPrivacyDialog.show(chat, "101", com.vktea.auth.Session.generation(), item.peerId));
        adapter.add(new Dialog(43, "Synthetic", "", "", 1, true));
        DialogsAdapter.DialogViewHolder holder = adapter.onCreateViewHolder(new FrameLayout(chat), 0);
        adapter.onBindViewHolder(holder, 0);
        assertTrue(holder.itemView.performLongClick());
        AlertDialog dialog = (AlertDialog) ShadowDialog.getLatestDialog();
        dialog.getListView().performItemClick(dialog.getListView().getChildAt(1), 1, 1);
        assertEquals(ChatPrivacyPreferences.ReadMode.HIDE,
                ChatPrivacyPreferences.readMode(context, "101", 43));
        assertEquals(0, count("messages.markAsRead"));
        assertNull(shadowOf(chat).getNextStartedActivity());
    }

    @Test public void switchingAccountWhileDialogOpenCannotSetPreviousAccountPreference() {
        ChatPrivacyPreferences.setHideReadReceipts(context, true);
        FakeChat chat = open();
        ChatPrivacyDialog.show(chat, "101", com.vktea.auth.Session.generation(), 42);
        AlertDialog dialog = (AlertDialog) ShadowDialog.getLatestDialog();
        context.getSharedPreferences("session", Context.MODE_PRIVATE).edit().putString("user_id", "102").commit();
        dialog.getListView().performItemClick(dialog.getListView().getChildAt(1), 1, 1);
        assertEquals(ChatPrivacyPreferences.ReadMode.INHERIT,
                ChatPrivacyPreferences.readMode(context, "101", 42));
        assertEquals(ChatPrivacyPreferences.ReadMode.INHERIT,
                ChatPrivacyPreferences.readMode(context, "102", 42));
        assertEquals(0, count("messages.markAsRead"));
    }

    @Test public void peerTypingReplacesTheSubtitleAndExpiresAfterSevenSeconds() throws Exception {
        FakeChat chat = open();
        android.widget.TextView status = chat.findViewById(R.id.chat_peer_status);
        assertNotEquals(View.VISIBLE, status.getVisibility());
        chat.onLivePeerActivity(43, 42, true);
        chat.onLivePeerActivity(42, 101, true);
        assertNotEquals(View.VISIBLE, status.getVisibility());
        chat.onLivePeerActivity(42, 7, true);
        assertEquals(View.VISIBLE, status.getVisibility());
        assertTrue(status.getText().toString().startsWith("печатает ..."));
        shadowOf(Looper.getMainLooper()).idleFor(Duration.ofSeconds(8));
        assertNotEquals(View.VISIBLE, status.getVisibility());
    }

    @Test public void ownTypingIsSentOncePerFiveSecondsUnlessHidden() throws Exception {
        FakeChat chat = open();
        EditText input = chat.findViewById(R.id.chat_input);
        input.setText("hi");
        assertEquals(1, count("messages.setActivity"));
        assertTrue(FakeApi.parameters.contains("peer_id=42&type=typing"));
        input.setText("hi again");
        assertEquals(1, count("messages.setActivity"));
        ChatPrivacyPreferences.setHideTyping(context, true);
        shadowOf(Looper.getMainLooper()).idleFor(Duration.ofSeconds(6));
        input.setText("more");
        assertEquals(1, count("messages.setActivity"));
        ChatPrivacyPreferences.setHideTyping(context, false);
        shadowOf(Looper.getMainLooper()).idleFor(Duration.ofSeconds(6));
        input.setText("even more");
        assertEquals(2, count("messages.setActivity"));
    }

    @Test public void perDialogHiddenTypingOverridesTheGlobalSwitch() throws Exception {
        assertFalse(ChatPrivacyPreferences.hideTyping(context, "101", 42));
        ChatPrivacyPreferences.setHideTyping(context, true);
        assertTrue(ChatPrivacyPreferences.hideTyping(context, "101", 42));
        ChatPrivacyPreferences.setTypingHidden(context, "101", 42, false);
        assertFalse(ChatPrivacyPreferences.hideTyping(context, "101", 42));
        assertTrue(ChatPrivacyPreferences.hideTyping(context, "101", 43));
        ChatPrivacyPreferences.setHideTyping(context, false);
        assertFalse(ChatPrivacyPreferences.hideTyping(context, "101", 42));
    }

    private static int count(String method) {
        int result = 0;
        for (String name : FakeApi.methods) if (name.equals(method)) result++;
        return result;
    }

    public static class FakeChat extends ChatActivity {
        @Override protected void prefetchStickers() { }
        VKApi.Callback history;
        boolean focused = true;
        @Override public boolean hasWindowFocus() { return focused; }
        @Override protected void requestHistory(VKApi.Callback callback) { history = callback; }
        @Override protected void subscribeLiveUpdates() { }
        @Override protected void unsubscribeLiveUpdates() { }
    }

    @Implements(value = VKApi.class, isInAndroidSdk = false)
    public static class FakeApi {
        static final List<String> methods = new ArrayList<>();
        static final List<String> parameters = new ArrayList<>();
        static final List<java.util.function.BooleanSupplier> guards = new ArrayList<>();
        static boolean defer;
        static boolean returnCursor;
        static long cursor;
        @Implementation protected static void get(Context context, String method, String params, VKApi.Callback callback) {
            methods.add(method);
            if (returnCursor && "messages.getConversationsById".equals(method)) {
                try { callback.success(new JSONObject("{response:{items:[{peer:{id:42},in_read:" + cursor + "}]}}")); }
                catch (org.json.JSONException ignored) { throw new AssertionError(ignored); }
            }
        }
        @Implementation protected static void get(Context context, String method, String params, VKApi.Callback callback, String version) {
            methods.add(method);
        }
        @Implementation protected static void mutateGuarded(Context context, String method, String params,
                                                             VKApi.Callback callback, java.util.function.BooleanSupplier guard) {
            if (defer) { guards.add(guard); return; }
            if (guard.getAsBoolean()) {
                methods.add(method); parameters.add(params);
                try { callback.success(new JSONObject("{response:1}")); }
                catch (org.json.JSONException ignored) { throw new AssertionError(ignored); }
            }
        }
    }
}
