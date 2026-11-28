package com.vktea.msg;

import static org.junit.Assert.*;
import static org.robolectric.Shadows.shadowOf;

import android.content.Context;
import android.content.Intent;
import android.os.Looper;
import android.widget.EditText;
import android.widget.FrameLayout;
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
        context.getSharedPreferences("session", Context.MODE_PRIVATE).edit()
                .putString("access_token", "synthetic-token").putString("user_id", "101").commit();
        FakeApi.methods.clear();
    }

    @After public void cleanup() {
        if (controller != null) controller.close();
        context.getSharedPreferences("settings", Context.MODE_PRIVATE).edit().clear().commit();
        context.getSharedPreferences("chat_read_receipt_overrides", Context.MODE_PRIVATE).edit().clear().commit();
        context.getSharedPreferences("session", Context.MODE_PRIVATE).edit().clear().commit();
    }

    private FakeChat open() {
        Intent intent = new Intent(context, FakeChat.class).putExtra(ChatActivity.EXTRA_PEER_ID, 42L);
        controller = Robolectric.buildActivity(FakeChat.class, intent).setup();
        return controller.get();
    }

    @Test public void defaultsToPreviousReadBehavior() {
        assertFalse(ChatPrivacyPreferences.hideReadReceipts(context));
        open();
        assertEquals(1, count("messages.markAsRead"));
    }

    @Test public void hideReadBlocksOpenAndNewMessagesUntilDisabled() throws Exception {
        ChatPrivacyPreferences.setHideReadReceipts(context, true);
        FakeChat chat = open();
        assertEquals(0, count("messages.markAsRead"));
        chat.history.success(new JSONObject("{response:{items:[{id:1,from_id:42,text:'First'}]}}"));
        shadowOf(Looper.getMainLooper()).idle();
        chat.onLiveMessagesChanged();
        chat.history.success(new JSONObject("{response:{items:[{id:2,from_id:42,text:'Second'}]}}"));
        shadowOf(Looper.getMainLooper()).idle();
        assertEquals(0, count("messages.markAsRead"));
        ChatPrivacyPreferences.setHideReadReceipts(context, false);
        chat.onLiveMessagesChanged();
        chat.history.success(new JSONObject("{response:{items:[{id:3,from_id:42,text:'Third'}]}}"));
        shadowOf(Looper.getMainLooper()).idle();
        assertEquals(1, count("messages.markAsRead"));
    }

    @Test public void inputDoesNotSendTypingStatus() {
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

    @Test public void explicitSendOverridesGlobalHide() {
        ChatPrivacyPreferences.setHideReadReceipts(context, true);
        ChatPrivacyPreferences.setReadMode(context, "101", 42, ChatPrivacyPreferences.ReadMode.SEND);
        open();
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

    private static int count(String method) {
        int result = 0;
        for (String name : FakeApi.methods) if (name.equals(method)) result++;
        return result;
    }

    public static class FakeChat extends ChatActivity {
        VKApi.Callback history;
        @Override protected void requestHistory(VKApi.Callback callback) { history = callback; }
        @Override protected void subscribeLiveUpdates() { }
        @Override protected void unsubscribeLiveUpdates() { }
    }

    @Implements(value = VKApi.class, isInAndroidSdk = false)
    public static class FakeApi {
        static final List<String> methods = new ArrayList<>();
        @Implementation protected static void get(Context context, String method, String params, VKApi.Callback callback) {
            methods.add(method);
        }
        @Implementation protected static void get(Context context, String method, String params, VKApi.Callback callback, String version) {
            methods.add(method);
        }
    }
}
