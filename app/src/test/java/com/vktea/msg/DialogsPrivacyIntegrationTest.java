package com.vktea.msg;

import static org.junit.Assert.*;
import static org.robolectric.Shadows.shadowOf;

import android.content.Context;
import androidx.appcompat.app.AlertDialog;
import androidx.recyclerview.widget.RecyclerView;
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
import org.robolectric.shadows.ShadowDialog;
import java.util.ArrayList;
import java.util.List;

/** The real fragment and adapter bind synthetic data; no VK request is made. */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 28, shadows = DialogsPrivacyIntegrationTest.Api.class)
@LooperMode(LooperMode.Mode.PAUSED)
public class DialogsPrivacyIntegrationTest {
    private Context context;
    private ActivityController<DialogsFragmentTest.Host> controller;

    @Before public void setup() {
        context = RuntimeEnvironment.getApplication();
        context.getSharedPreferences("session", Context.MODE_PRIVATE).edit().clear()
                .putString("access_token", "synthetic-token").putString("user_id", "101").commit();
        context.getSharedPreferences("chat_read_receipt_overrides", Context.MODE_PRIVATE).edit().clear().commit();
        Api.methods.clear();
        controller = Robolectric.buildActivity(DialogsFragmentTest.Host.class).setup();
    }

    @After public void cleanup() {
        controller.close();
        context.getSharedPreferences("session", Context.MODE_PRIVATE).edit().clear().commit();
        context.getSharedPreferences("chat_read_receipt_overrides", Context.MODE_PRIVATE).edit().clear().commit();
    }

    @Test public void longPressFromFragmentSetsOverrideBeforeOpeningChat() throws Exception {
        DialogsFragmentTest.OfflineDialogs fragment = controller.get().fragment;
        fragment.dialogs.get(0).success(new JSONObject("{response:{items:[{message:{user_id:42,title:'Synthetic'}}]}}"));
        RecyclerView list = fragment.requireView().findViewById(R.id.dialogs_list);
        DialogsAdapter adapter = (DialogsAdapter) list.getAdapter();
        assertNotNull(adapter);
        assertEquals(1, adapter.getItemCount());
        DialogsAdapter.DialogViewHolder holder = adapter.onCreateViewHolder(list, 0);
        adapter.onBindViewHolder(holder, 0);
        assertTrue(holder.itemView.performLongClick());
        // Классика: как в Coffee, долгое нажатие предлагает поиск, чтение, очистку истории и приватность.
        AlertDialog chooser = (AlertDialog) ShadowDialog.getLatestDialog();
        assertEquals(4, chooser.getListView().getAdapter().getCount());
        chooser.getListView().performItemClick(chooser.getListView().getChildAt(3), 3, 3);
        AlertDialog dialog = (AlertDialog) ShadowDialog.getLatestDialog();
        assertNotNull(dialog);
        assertTrue(dialog.isShowing());
        dialog.getListView().performItemClick(dialog.getListView().getChildAt(1), 1, 1);
        assertEquals(ChatPrivacyPreferences.ReadMode.HIDE,
                ChatPrivacyPreferences.readMode(context, "101", 42));
        assertFalse(Api.methods.contains("messages.markAsRead"));
        assertNull(shadowOf(controller.get()).getNextStartedActivity());
    }

    @Implements(value = VKApi.class, isInAndroidSdk = false)
    public static class Api {
        static final List<String> methods = new ArrayList<>();
        @Implementation protected static void get(Context context, String method, String params, VKApi.Callback callback) {
            methods.add(method);
        }
        @Implementation protected static void get(Context context, String method, String params, VKApi.Callback callback, String version) {
            methods.add(method);
        }
    }
}
