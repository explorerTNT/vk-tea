package com.vktea.msg;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;
import static org.robolectric.Shadows.shadowOf;

import android.content.Context;
import android.content.Intent;
import android.os.Bundle;
import android.os.Looper;
import android.view.MenuItem;
import android.view.View;
import android.widget.FrameLayout;
import android.widget.ListAdapter;

import androidx.appcompat.app.AlertDialog;
import androidx.appcompat.app.AppCompatActivity;
import androidx.recyclerview.widget.RecyclerView;

import com.vktea.MainActivity;
import com.vktea.R;
import com.vktea.api.VKApi;
import com.vktea.auth.Session;
import com.vktea.msg.DialogsFragmentTest.OfflineDialogs;
import com.vktea.msg.info.ChatSearchActivity;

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
import org.robolectric.annotation.Implements;
import org.robolectric.annotation.Implementation;
import org.robolectric.annotation.LooperMode;
import org.robolectric.shadows.ShadowDialog;
import org.robolectric.util.ReflectionHelpers;

import java.util.ArrayList;
import java.util.List;

/** Откуда открываются сведения о беседе и поиск: тап по шапке чата и долгое нажатие на диалоге. */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 28, shadows = ChatInfoEntryTest.Api.class)
@LooperMode(LooperMode.Mode.PAUSED)
public class ChatInfoEntryTest {
    private static final long CHAT = 2_000_000_007L;
    private ActivityController<?> controller;
    /** Идентификатор «Избранного» хранится статически и не должен перетекать в другие тесты. */
    private long previousSelfId;

    @Before public void classic() {
        Context context = RuntimeEnvironment.getApplication();
        previousSelfId = DialogsParser.selfId();
        Session.save(context, "synthetic-entry-token", "42");
        context.getSharedPreferences("appearance", Context.MODE_PRIVATE).edit().remove("style_b").commit();
        Api.calls.clear();
    }

    @After public void close() {
        if (controller != null) controller.close();
        Context context = RuntimeEnvironment.getApplication();
        context.getSharedPreferences("appearance", Context.MODE_PRIVATE).edit().remove("style_b").commit();
        Session.clear(context);
        DialogsParser.setSelfId(previousSelfId);
    }

    private void modern(boolean modern) {
        RuntimeEnvironment.getApplication().getSharedPreferences("appearance", Context.MODE_PRIVATE)
                .edit().putBoolean("style_b", modern).commit();
    }

    private EntryChat chat(long peerId, long anchor) {
        controller = Robolectric.buildActivity(EntryChat.class, new Intent(RuntimeEnvironment.getApplication(),
                EntryChat.class).putExtra(ChatActivity.EXTRA_PEER_ID, peerId)
                .putExtra(ChatActivity.EXTRA_TITLE, "Synthetic peer")
                .putExtra(ChatActivity.EXTRA_MESSAGE_ID, anchor)).setup();
        return (EntryChat) controller.get();
    }

    private static View header(ChatActivity activity) {
        return (View) activity.findViewById(R.id.chat_peer_name).getParent();
    }

    private static int rewindCalls() {
        int found = 0;
        for (String call : Api.calls) if (call.contains("start_message_id=")) found++;
        return found;
    }

    @Test public void tappingTheHeaderOfAChatOpensItsInfo() {
        EntryChat activity = chat(CHAT, 0);
        header(activity).performClick();
        assertTrue(activity.infoOpened);
        assertEquals(CHAT, activity.infoPeer);
        assertFalse(activity.searchOpened);
        assertNull(shadowOf(activity).getNextStartedActivity());
    }

    @Test public void tappingTheHeaderOfAPersonOpensTheProfileInTheClassicTheme() {
        EntryChat activity = chat(42, 0);
        header(activity).performClick();
        assertFalse(activity.infoOpened);
        Intent opened = shadowOf(activity).getNextStartedActivity();
        assertEquals(MainActivity.class.getName(), opened.getComponent().getClassName());
        assertEquals(42L, opened.getLongExtra(MainActivity.EXTRA_OPEN_PROFILE, 0));
    }

    @Test public void tappingTheHeaderOfAPersonOpensTheSharedMaterialsInTheModernTheme() {
        modern(true);
        EntryChat activity = chat(42, 0);
        header(activity).performClick();
        assertTrue(activity.infoOpened);
        assertEquals(42L, activity.infoPeer);
        assertNull(shadowOf(activity).getNextStartedActivity());
    }

    @Test public void theSearchKeyBelongsToTheModernHeader() {
        EntryChat classic = chat(CHAT, 0);
        assertEquals(View.GONE, classic.findViewById(R.id.chat_search).getVisibility());
        controller.close();
        modern(true);
        EntryChat activity = chat(CHAT, 0);
        assertEquals(View.VISIBLE, activity.findViewById(R.id.chat_search).getVisibility());
        activity.findViewById(R.id.chat_search).performClick();
        assertTrue(activity.searchOpened);
    }

    @Test public void aFoundMessageInsideTheLatestHistoryNeedsNoExtraRequest() throws Exception {
        EntryChat activity = chat(CHAT, 5);
        deliver(activity, 3, 5);
        RecyclerView list = activity.findViewById(R.id.chat_list);
        assertEquals(2, list.getAdapter().getItemCount());
        assertEquals(0, rewindCalls());
    }

    @Test public void aFoundMessageOutsideTheLatestHistoryIsLoadedAround() throws Exception {
        EntryChat activity = chat(CHAT, 99);
        deliver(activity, 1, 2, 3);
        assertEquals(1, rewindCalls());
        String call = Api.calls.get(Api.calls.size() - 1);
        assertTrue(call.startsWith("messages.getHistory"));
        assertTrue(call.contains("start_message_id=99"));
        Api.last.success(new JSONObject("{\"response\":{\"items\":["
                + "{\"id\":99,\"from_id\":42,\"date\":1000,\"text\":\"Found\",\"out\":1}]}}"));
        shadowOf(Looper.getMainLooper()).idle();
        RecyclerView list = activity.findViewById(R.id.chat_list);
        assertTrue(((ChatMessagesAdapter) list.getAdapter()).findMessagePosition(99) >= 0);
    }

    @Test public void aLongPressOnADialogOffersSearchInTheClassicTheme() throws Exception {
        SearchDialogs fragment = dialogs();
        AlertDialog chooser = (AlertDialog) ShadowDialog.getLatestDialog();
        // Coffee DialogHolder: поиск, чтение, очистка истории; четвёртый пункт - наша приватность.
        assertEquals(4, chooser.getListView().getAdapter().getCount());
        assertEquals(fragment.getString(R.string.chat_search_in_dialog, "Synthetic room"),
                chooser.getListView().getAdapter().getItem(0).toString());
        assertEquals(fragment.getString(R.string.dialog_action_read),
                chooser.getListView().getAdapter().getItem(1).toString());
        assertEquals(fragment.getString(R.string.dialog_action_clear),
                chooser.getListView().getAdapter().getItem(2).toString());
        assertEquals(0, fragment.searches);
        chooser.getListView().performItemClick(chooser.getListView().getChildAt(0), 0, 0);
        assertEquals(1, fragment.searches);
        assertEquals(CHAT, fragment.searchPeer);
        assertEquals("Synthetic room", fragment.searchTitle);
    }

    @Test public void readingAndClearingADialogAskTheServerLikeInCoffee() throws Exception {
        SearchDialogs fragment = dialogs();
        AlertDialog chooser = (AlertDialog) ShadowDialog.getLatestDialog();
        chooser.getListView().performItemClick(chooser.getListView().getChildAt(1), 1, 1);
        assertEquals(java.util.Collections.singletonList("messages.markAsRead peer_id=" + CHAT), fragment.actions);

        fragment = dialogs();
        chooser = (AlertDialog) ShadowDialog.getLatestDialog();
        chooser.getListView().performItemClick(chooser.getListView().getChildAt(2), 2, 2);
        AlertDialog confirm = (AlertDialog) ShadowDialog.getLatestDialog();
        assertEquals(fragment.getString(R.string.dialog_action_clear_confirm),
                ((android.widget.TextView) confirm.findViewById(android.R.id.message)).getText().toString());
        // Новый экземпляр экрана: очистка уходит на сервер только после подтверждения.
        assertEquals(0, fragment.actions.size());
        confirm.getButton(AlertDialog.BUTTON_POSITIVE).performClick();
        shadowOf(Looper.getMainLooper()).idle();
        assertEquals(1, fragment.actions.size());
        assertEquals("messages.deleteConversation peer_id=" + CHAT, fragment.actions.get(0));
    }

    @Test public void aLongPressOnADialogOpensPrivacyRightAwayInTheModernTheme() throws Exception {
        modern(true);
        SearchDialogs fragment = dialogs();
        AlertDialog latest = (AlertDialog) ShadowDialog.getLatestDialog();
        // Приватность в Tea открывается списком с отметками; пункта поиска в нём нет.
        ListAdapter items = latest.getListView().getAdapter();
        assertNotNull(items);
        for (int index = 0; index < items.getCount(); index++)
            assertFalse(items.getItem(index).toString().startsWith("Поиск"));
        assertEquals(0, fragment.searches);
    }

    @Test public void theClassicChatMenuOffersAttachmentsAndTheModernOneDoesNot() {
        EntryChat classic = chat(42, 0);
        classic.findViewById(R.id.chat_privacy).performClick();
        assertTrue(pressAttachmentsItem(popupOf(classic), classic));
        assertTrue(classic.attachmentsOpened);
        controller.close();
        modern(true);
        EntryChat current = chat(42, 0);
        current.findViewById(R.id.chat_privacy).performClick();
        assertFalse(pressAttachmentsItem(popupOf(current), current));
        assertFalse(current.attachmentsOpened);
    }

    /** Меню шапки чата хранится в самом экране, как в группах. */
    private static androidx.appcompat.widget.PopupMenu popupOf(ChatActivity chat) {
        Object menu = ReflectionHelpers.getField(chat, "privacyMenu");
        assertNotNull(menu);
        return (androidx.appcompat.widget.PopupMenu) menu;
    }

    /** Нажимает пункт «Вложения» всплывающего меню, если он там есть. */
    private static boolean pressAttachmentsItem(androidx.appcompat.widget.PopupMenu popup, Context context) {
        String title = context.getString(R.string.chat_info_attachments);
        for (int index = 0; index < popup.getMenu().size(); index++) {
            MenuItem item = popup.getMenu().getItem(index);
            if (title.contentEquals(item.getTitle()))
                return popup.getMenu().performIdentifierAction(item.getItemId(), 0);
        }
        return false;
    }

    /** Список диалогов с одной беседой и долгое нажатие на неё. */
    private SearchDialogs dialogs() throws Exception {
        controller = Robolectric.buildActivity(DialogsHost.class).setup();
        SearchDialogs fragment = ((DialogsHost) controller.get()).fragment;
        fragment.dialogs.get(0).success(new JSONObject("{\"response\":{\"items\":["
                + "{\"message\":{\"chat_id\":7,\"user_id\":7001,\"title\":\"Synthetic room\","
                + "\"photo_100\":\"file:///synthetic-room.png\"}}]}}"));
        shadowOf(Looper.getMainLooper()).idle();
        RecyclerView list = fragment.requireView().findViewById(R.id.dialogs_list);
        RecyclerView.Adapter adapter = list.getAdapter();
        RecyclerView.ViewHolder holder = adapter.onCreateViewHolder(list, 0);
        adapter.onBindViewHolder(holder, 0);
        assertTrue(holder.itemView.performLongClick());
        return fragment;
    }

    private static void deliver(EntryChat activity, long... ids) throws Exception {
        StringBuilder items = new StringBuilder();
        for (long id : ids) {
            if (items.length() > 0) items.append(',');
            items.append("{\"id\":").append(id).append(",\"from_id\":42,\"date\":").append(1000 + id)
                    .append(",\"text\":\"Synthetic ").append(id).append("\"}");
        }
        activity.pending.success(new JSONObject("{\"response\":{\"profiles\":[{\"id\":42,\"first_name\":\"Test\","
                + "\"last_name\":\"Peer\",\"online\":1}],\"items\":[" + items + "]}}"));
        shadowOf(Looper.getMainLooper()).idle();
    }

    @Implements(value = VKApi.class, isInAndroidSdk = false)
    public static class Api {
        static final List<String> calls = new ArrayList<>();
        static VKApi.Callback last;
        @Implementation protected static void get(Context context, String method, String params,
                                                  VKApi.Callback callback) {
            record(method, params, callback);
        }
        @Implementation protected static void get(Context context, String method, String params,
                                                  VKApi.Callback callback, String version) {
            record(method, params, callback);
        }
        private static void record(String method, String params, VKApi.Callback callback) {
            calls.add(method + " " + params);
            last = callback;
        }
    }

    @Test public void aClassicBubbleTapOpensTheMessageMenu() throws Exception {
        ChatMessage sentinel = ChatHistoryParser.parse(new JSONObject("{\"response\":{\"items\":[{\"id\":5,"
                + "\"from_id\":7,\"peer_id\":2000000007,\"date\":1700000000,\"text\":\"hi\",\"out\":0}]}}"),
                CHAT).get(0);
        EntryChat classicChat = chat(CHAT, 0);
        callbackOf(classicChat).onMessageClicked(sentinel);
        assertEquals(1, classicChat.menus);
        controller.close();
        modern(true);
        EntryChat modernChat = chat(42, 0);
        callbackOf(modernChat).onMessageClicked(sentinel);
        assertEquals(0, modernChat.menus);
    }

    private static ChatMessagesAdapter.Callback callbackOf(ChatActivity activity) {
        return ReflectionHelpers.callInstanceMethod(activity, "chatCallback");
    }

    public static class EntryChat extends ChatActivityTest.OfflineChat {
        boolean infoOpened, searchOpened, attachmentsOpened;
        int menus;
        long infoPeer;
        @Override protected void openChatInfo() {
            infoOpened = true;
            infoPeer = getIntent().getLongExtra(ChatActivity.EXTRA_PEER_ID, 0);
        }
        @Override protected void openChatSearch() { searchOpened = true; }
        @Override protected void openAttachments() { attachmentsOpened = true; }
        @Override protected void openMessageMenu(ChatMessage message) { menus++; }
    }

    public static class SearchDialogs extends OfflineDialogs {
        int searches;
        long searchPeer;
        String searchTitle;
        final List<String> actions = new ArrayList<>();
        @Override protected void openChatSearch(Dialog dialog) {
            searches++;
            searchPeer = dialog.peerId;
            searchTitle = dialog.title;
        }
        @Override protected void runDialogAction(String method, String params, Runnable onSuccess) {
            actions.add(method + " " + params);
        }
    }

    public static class DialogsHost extends AppCompatActivity {
        SearchDialogs fragment;
        @Override protected void onCreate(Bundle state) {
            super.onCreate(state);
            FrameLayout content = new FrameLayout(this);
            content.setId(R.id.content);
            setContentView(content);
            fragment = new SearchDialogs();
            getSupportFragmentManager().beginTransaction().replace(R.id.content, fragment).commitNow();
        }
    }
}
