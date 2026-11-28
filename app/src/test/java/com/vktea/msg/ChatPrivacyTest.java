package com.vktea.msg;

import static org.junit.Assert.*;
import static org.robolectric.Shadows.shadowOf;

import android.content.Context;
import android.content.Intent;
import android.os.Looper;
import android.widget.EditText;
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
        context.getSharedPreferences("session", Context.MODE_PRIVATE).edit()
                .putString("access_token", "synthetic-token").putString("user_id", "101").commit();
        FakeApi.methods.clear();
    }

    @After public void cleanup() {
        if (controller != null) controller.close();
        context.getSharedPreferences("settings", Context.MODE_PRIVATE).edit().clear().commit();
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
