package com.vktea.msg.info;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertSame;
import static org.junit.Assert.assertTrue;
import static org.robolectric.Shadows.shadowOf;

import android.content.Context;
import android.content.Intent;
import android.os.Looper;
import android.view.View;
import android.view.inputmethod.EditorInfo;
import android.widget.EditText;
import android.widget.TextView;

import androidx.appcompat.app.AlertDialog;
import androidx.appcompat.view.menu.MenuBuilder;
import androidx.recyclerview.widget.RecyclerView;

import com.google.android.material.tabs.TabLayout;
import com.vktea.R;
import com.vktea.auth.Session;
import com.vktea.friends.Friend;
import com.vktea.friends.FriendsRepository;
import com.vktea.msg.info.ChatInfoAdapter.Type;
import com.vktea.msg.info.ChatInfoModels.ChatInfo;
import com.vktea.msg.info.ChatInfoModels.Members;
import com.vktea.msg.info.ChatInfoFixtures;

import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.Robolectric;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.android.controller.ActivityController;
import org.robolectric.annotation.Config;
import org.robolectric.annotation.LooperMode;
import org.robolectric.shadows.ShadowDialog;
import org.robolectric.shadows.ShadowToast;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

/** Экран беседы без сети: классический список повторяет Coffee, современная тема раскладывает всё по вкладкам. */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 28)
@LooperMode(LooperMode.Mode.PAUSED)
public class ChatInfoActivityTest {
    private static final long PEER = ChatInfoFixtures.PEER, ME = ChatInfoFixtures.ME;

    private ActivityController<TestActivity> controller;
    private TestActivity activity;
    private FakeChatInfoRepository repository;

    @Before public void session() {
        Context context = RuntimeEnvironment.getApplication();
        Session.save(context, "synthetic-chat-info-token", Long.toString(ME));
        context.getSharedPreferences("appearance", Context.MODE_PRIVATE).edit().remove("style_b").commit();
        context.getSharedPreferences("notify", Context.MODE_PRIVATE).edit().clear().commit();
    }

    @After public void close() {
        if (controller != null) controller.close();
        Context context = RuntimeEnvironment.getApplication();
        context.getSharedPreferences("appearance", Context.MODE_PRIVATE).edit().remove("style_b").commit();
        context.getSharedPreferences("notify", Context.MODE_PRIVATE).edit().clear().commit();
        Session.clear(context);
    }

    private void open(long peerId, boolean modern) {
        RuntimeEnvironment.getApplication().getSharedPreferences("appearance", Context.MODE_PRIVATE)
                .edit().putBoolean("style_b", modern).commit();
        Intent intent = new Intent(RuntimeEnvironment.getApplication(), TestActivity.class)
                .putExtra(ChatInfoActivity.EXTRA_PEER_ID, peerId);
        controller = Robolectric.buildActivity(TestActivity.class, intent).setup();
        activity = controller.get();
        repository = activity.fake;
    }

    private void deliver(ChatInfo info, Members members) {
        repository.info.success(info);
        shadowOf(Looper.getMainLooper()).idle();
        if (members != null) {
            repository.members.success(members);
            shadowOf(Looper.getMainLooper()).idle();
        }
    }

    private RecyclerView list() { return activity.findViewById(R.id.chat_info_list); }
    private ChatInfoAdapter adapter() { return (ChatInfoAdapter) list().getAdapter(); }

    private List<Type> types() {
        List<Type> types = new ArrayList<>();
        for (int index = 0; index < adapter().getItemCount(); index++)
            types.add(Type.values()[adapter().getItemViewType(index)]);
        return types;
    }

    private View row(int position) {
        RecyclerView.ViewHolder holder = adapter().onCreateViewHolder(list(), adapter().getItemViewType(position));
        adapter().onBindViewHolder(holder, position);
        return holder.itemView;
    }

    private String text(int position, int id) {
        return ((TextView) row(position).findViewById(id)).getText().toString();
    }

    private int memberRow(String name) {
        for (int index = 0; index < adapter().getItemCount(); index++) {
            if (adapter().getItemViewType(index) == Type.MEMBER.ordinal()
                    && name.equals(text(index, R.id.chat_member_name))) return index;
        }
        return -1;
    }

    private boolean canRemove(String name) {
        int position = memberRow(name);
        return position >= 0 && row(position).findViewById(R.id.chat_member_remove).getVisibility() == View.VISIBLE;
    }

    private static AlertDialog latest() { return (AlertDialog) ShadowDialog.getLatestDialog(); }

    private static void pick(AlertDialog dialog, int index) {
        dialog.getListView().performItemClick(dialog.getListView().getChildAt(index), index, index);
    }

    /** Кнопка диалога отвечает через главный поток, поэтому после нажатия он прокручивается. */
    private static void press(AlertDialog dialog, int which) {
        dialog.getButton(which).performClick();
        shadowOf(Looper.getMainLooper()).idle();
    }

    /** Строку сначала прикрепляют к родителю: иначе системе при долгом нажатии некому показывать меню. */
    private View longPressRow(int position) {
        View row = row(position);
        new android.widget.FrameLayout(activity).addView(row);
        return row;
    }

    // ---- классическая тема -----------------------------------------------------------------------

    @Test public void classicListFollowsTheCoffeeRowOrder() {
        open(PEER, false);
        deliver(ChatInfoFixtures.chat(false, false), ChatInfoFixtures.members(true));
        assertEquals(Arrays.asList(Type.HEADER, Type.TITLE, Type.SWITCH, Type.SUMMARY, Type.PAD, Type.ATTACHMENTS,
                Type.TITLE, Type.ADD_MEMBER, Type.MEMBER, Type.MEMBER, Type.MEMBER, Type.MEMBER, Type.MEMBER,
                Type.PAD, Type.BUTTON), types());
        assertEquals(activity.getString(R.string.chat_info_notifications), text(1, R.id.chat_info_row_title));
        assertEquals(activity.getString(R.string.chat_info_sound), text(2, R.id.chat_info_switch_label));
        assertEquals(activity.getString(R.string.chat_info_dnd), text(3, R.id.chat_info_summary_title));
        assertEquals(activity.getString(R.string.chat_info_attachments), text(5, R.id.chat_info_row_text));
        assertEquals(activity.getString(R.string.chat_info_members), text(6, R.id.chat_info_row_title));
        assertEquals(activity.getString(R.string.chat_info_add_member), text(7, R.id.chat_info_add_label));
        assertEquals(activity.getString(R.string.chat_info_leave), text(14, R.id.chat_info_button));
        assertEquals("Synthetic room", ((EditText) row(0).findViewById(R.id.chat_info_name)).getText().toString());
        assertEquals(View.GONE, activity.findViewById(R.id.chat_info_state).getVisibility());
        assertEquals(View.GONE, activity.findViewById(R.id.chat_info_progress).getVisibility());
    }

    @Test public void creatorAndAdminsComeFirstWithCoffeeCaptions() {
        open(PEER, false);
        deliver(ChatInfoFixtures.chat(false, false), ChatInfoFixtures.members(true));
        assertEquals("Owner", text(8, R.id.chat_member_name));
        assertEquals(activity.getString(R.string.chat_info_creator), text(8, R.id.chat_member_subtitle));
        assertEquals("Admin", text(9, R.id.chat_member_name));
        assertEquals(activity.getString(R.string.chat_info_admin), text(9, R.id.chat_member_subtitle));
        assertEquals(activity.getString(R.string.chat_info_invited_by_m, "Owner"),
                text(memberRow("Me"), R.id.chat_member_subtitle));
        assertEquals(activity.getString(R.string.chat_info_invited_by_m, "Me"),
                text(memberRow("Invited by me"), R.id.chat_member_subtitle));
        assertEquals(activity.getString(R.string.chat_info_invited_by_m, "Owner"),
                text(memberRow("Invited by owner"), R.id.chat_member_subtitle));
        assertEquals(View.VISIBLE, row(memberRow("Owner")).findViewById(R.id.chat_member_online).getVisibility());
        assertEquals(View.GONE, row(memberRow("Me")).findViewById(R.id.chat_member_online).getVisibility());
    }

    @Test public void removeButtonFollowsTheCoffeeRule() {
        open(PEER, false);
        deliver(ChatInfoFixtures.chat(false, false), ChatInfoFixtures.members(true));
        // Обычный участник исключает только тех, кого пригласил сам, и не себя.
        assertFalse(canRemove("Owner"));
        assertFalse(canRemove("Admin"));
        assertFalse(canRemove("Me"));
        assertTrue(canRemove("Invited by me"));
        assertFalse(canRemove("Invited by owner"));
        // Создатель исключает всех, кроме себя.
        deliver(ChatInfoFixtures.chat(true, true), ChatInfoFixtures.members(true));
        assertTrue(canRemove("Admin"));
        assertTrue(canRemove("Invited by owner"));
        assertFalse(canRemove("Owner"));
        assertFalse(canRemove("Me"));
        // Вышедшему из беседы нельзя никого исключать.
        deliver(ChatInfoFixtures.chat(true, true), ChatInfoFixtures.members(false));
        assertEquals(Arrays.asList(Type.HEADER, Type.ATTACHMENTS, Type.BUTTON), types());
        assertFalse(canRemove("Invited by me"));
    }

    @Test public void removingAMemberAsksFirstAndSendsRemoveChatUser() {
        open(PEER, false);
        deliver(ChatInfoFixtures.chat(false, false), ChatInfoFixtures.members(true));
        row(memberRow("Invited by me")).findViewById(R.id.chat_member_remove).performClick();
        AlertDialog confirm = latest();
        assertEquals(activity.getString(R.string.chat_info_kick_confirm),
                ((TextView) confirm.findViewById(android.R.id.message)).getText().toString());
        assertEquals(0, repository.count("remove "));
        press(confirm, AlertDialog.BUTTON_POSITIVE);
        assertEquals("remove 9", repository.last());
        // После исключения список участников читается заново.
        repository.action.success(true);
        assertEquals("info " + PEER, repository.last());
    }

    @Test public void cancellingTheKickSendsNothing() {
        open(PEER, false);
        deliver(ChatInfoFixtures.chat(false, false), ChatInfoFixtures.members(true));
        row(memberRow("Invited by me")).findViewById(R.id.chat_member_remove).performClick();
        press(latest(), AlertDialog.BUTTON_NEGATIVE);
        assertEquals(0, repository.count("remove "));
    }

    @Test public void ownerCanAppointAndDismissAdminsFromTheMemberActions() {
        open(PEER, false);
        deliver(ChatInfoFixtures.chat(true, false), ChatInfoFixtures.members(true));
        assertTrue(longPressRow(memberRow("Invited by owner")).performLongClick());
        AlertDialog actions = latest();
        assertEquals(3, actions.getListView().getAdapter().getCount());
        assertEquals(activity.getString(R.string.chat_info_promote), actions.getListView().getAdapter().getItem(1).toString());
        pick(actions, 1);
        assertEquals("setAdmin 10 true", repository.last());
        repository.action.success(true);
        assertEquals("info " + PEER, repository.last());
    }

    @Test public void memberWithoutRightsSeesOnlyProfileAndKickForHisOwnInvitees() {
        open(PEER, false);
        deliver(ChatInfoFixtures.chat(false, false), ChatInfoFixtures.members(true));
        // Администратора и создателя трогать нельзя: долгое нажатие ничего не предлагает.
        assertFalse(longPressRow(memberRow("Admin")).performLongClick());
        assertEquals(0, repository.count("setAdmin "));
        assertTrue(longPressRow(memberRow("Invited by me")).performLongClick());
        AlertDialog actions = latest();
        assertEquals(2, actions.getListView().getAdapter().getCount());
        assertEquals(activity.getString(R.string.chat_info_profile), actions.getListView().getAdapter().getItem(0).toString());
        assertEquals(activity.getString(R.string.chat_info_kick), actions.getListView().getAdapter().getItem(1).toString());
    }

    @Test public void failedPromotionTellsTheVkCode() {
        open(PEER, false);
        deliver(ChatInfoFixtures.chat(true, false), ChatInfoFixtures.members(true));
        longPressRow(memberRow("Invited by owner")).performLongClick();
        pick(latest(), 1);
        repository.action.error(new ChatInfoError(ChatInfoError.Kind.ACCESS, 942, 0));
        assertEquals(activity.getString(R.string.chat_info_promote_failed, 942),
                ShadowToast.getTextOfLatestToast().toString());
    }

    @Test public void leavingAsksFirstAndSendsOwnIdToRemoveChatUser() {
        open(PEER, false);
        deliver(ChatInfoFixtures.chat(false, false), ChatInfoFixtures.members(true));
        row(14).performClick();
        assertEquals(activity.getString(R.string.chat_info_leave_confirm),
                ((TextView) latest().findViewById(android.R.id.message)).getText().toString());
        assertEquals(0, repository.count("remove "));
        press(latest(), AlertDialog.BUTTON_POSITIVE);
        assertEquals("remove " + ME, repository.last());
    }

    @Test public void leftChatOffersOnlyMaterialsAndReturn() {
        open(PEER, false);
        deliver(ChatInfoFixtures.chat(false, false), ChatInfoFixtures.members(false));
        assertEquals(Arrays.asList(Type.HEADER, Type.ATTACHMENTS, Type.BUTTON), types());
        assertEquals(activity.getString(R.string.chat_info_return), text(2, R.id.chat_info_button));
        assertFalse(row(0).findViewById(R.id.chat_info_name).isEnabled());
        row(1).performClick();
        assertEquals(1, activity.attachmentsOpened);
        row(2).performClick();
        assertEquals("invite " + ME, repository.last());
    }

    @Test public void renameIsSentOnlyWhenTheTitleReallyChanged() {
        open(PEER, false);
        deliver(ChatInfoFixtures.chat(false, false), ChatInfoFixtures.members(true));
        EditText name = row(0).findViewById(R.id.chat_info_name);
        name.setText("Synthetic room");
        name.onEditorAction(EditorInfo.IME_ACTION_DONE);
        assertEquals(0, repository.count("rename "));
        name.setText("Renamed room");
        name.onEditorAction(EditorInfo.IME_ACTION_DONE);
        assertEquals("rename Renamed room", repository.last());
        repository.action.success(true);
        assertEquals(activity.getString(R.string.chat_info_title_saved), ShadowToast.getTextOfLatestToast().toString());
        assertEquals("Renamed room", ((EditText) row(0).findViewById(R.id.chat_info_name)).getText().toString());
    }

    @Test public void soundSwitchAndDoNotDisturbSilenceTheConversation() {
        open(PEER, false);
        deliver(ChatInfoFixtures.chat(false, false), ChatInfoFixtures.members(true));
        Context context = RuntimeEnvironment.getApplication();
        androidx.appcompat.widget.SwitchCompat sound = row(2).findViewById(R.id.chat_info_switch);
        assertTrue(sound.isChecked());
        sound.performClick();
        assertTrue(context.getSharedPreferences("notify", Context.MODE_PRIVATE).getBoolean("mute" + PEER, false));
        assertEquals("mute false 0", repository.last());
        repository.action.success(true);
        row(3).performClick();
        AlertDialog periods = latest();
        String[] options = activity.getResources().getStringArray(R.array.chat_info_dnd_options);
        assertEquals(options.length, periods.getListView().getAdapter().getCount());
        pick(periods, options.length - 1);
        assertEquals(Long.MAX_VALUE, context.getSharedPreferences("notify", Context.MODE_PRIVATE)
                .getLong("dnd" + PEER, 0L));
        assertEquals("mute false -1", repository.last());
        repository.action.success(true);
        // Пока режим включён, строка предлагает его отменить.
        row(3).performClick();
        AlertDialog cancel = latest();
        android.widget.TextView cancelTitle = cancel.getWindow().findViewById(androidx.appcompat.R.id.alertTitle);
        assertEquals(activity.getString(R.string.chat_info_dnd_cancel), cancelTitle.getText().toString());
        press(cancel, AlertDialog.BUTTON_POSITIVE);
        assertEquals(0L, context.getSharedPreferences("notify", Context.MODE_PRIVATE).getLong("dnd" + PEER, -1L));
        assertEquals("mute false 0", repository.last());
    }

    @Test public void attachmentsRowAndMemberTapLeadToTheirScreens() {
        open(PEER, false);
        deliver(ChatInfoFixtures.chat(false, false), ChatInfoFixtures.members(true));
        row(5).performClick();
        assertEquals(1, activity.attachmentsOpened);
        row(memberRow("Admin")).performClick();
        Intent opened = shadowOf(activity).getNextStartedActivity();
        assertEquals(com.vktea.MainActivity.class.getName(), opened.getComponent().getClassName());
        assertEquals(8L, opened.getLongExtra(com.vktea.MainActivity.EXTRA_OPEN_PROFILE, 0L));
    }

    @Test public void loadFailureShowsTheVkCodeAndOffersRetry() {
        open(PEER, false);
        repository.info.error(new ChatInfoError(ChatInfoError.Kind.ACCESS, 15, 0));
        TextView state = activity.findViewById(R.id.chat_info_state);
        assertEquals(View.VISIBLE, state.getVisibility());
        assertEquals(activity.getString(R.string.chat_info_error_load_code, 15), state.getText().toString());
        assertEquals(View.VISIBLE, activity.findViewById(R.id.chat_info_retry).getVisibility());
        assertEquals(View.GONE, activity.findViewById(R.id.chat_info_progress).getVisibility());
        activity.findViewById(R.id.chat_info_retry).performClick();
        assertEquals(2, repository.count("info "));
    }

    @Test public void missingMembersPermissionMeansTheUserLeftTheChat() {
        open(PEER, false);
        repository.info.success(ChatInfoFixtures.chat(false, false));
        shadowOf(Looper.getMainLooper()).idle();
        repository.members.error(ChatInfoFixtures.api(15));
        assertEquals(Arrays.asList(Type.HEADER, Type.ATTACHMENTS, Type.BUTTON), types());
        assertEquals(activity.getString(R.string.chat_info_return), text(2, R.id.chat_info_button));
    }

    @Test public void memberPickerOffersFriendsWhoAreNotInTheChatYet() {
        open(PEER, false);
        deliver(ChatInfoFixtures.chat(false, false), ChatInfoFixtures.members(true));
        activity.friends.add(new Friend(9, "Already", "Here", "", false, false, 0, 0, ""));
        activity.friends.add(new Friend(11, "New", "Guest", "", true, false, 0, 0, ""));
        row(7).performClick();
        AlertDialog picker = latest();
        assertTrue(picker.isShowing());
        RecyclerView candidates = (RecyclerView) findRecycler(picker.getWindow().getDecorView());
        assertEquals(1, candidates.getAdapter().getItemCount());
        RecyclerView.ViewHolder row = candidates.getAdapter()
                .onCreateViewHolder(candidates, candidates.getAdapter().getItemViewType(0));
        candidates.getAdapter().onBindViewHolder(row, 0);
        assertEquals("New Guest", ((TextView) row.itemView.findViewById(R.id.chat_member_name)).getText().toString());
        row.itemView.performClick();
        assertEquals("invite 11", repository.last());
        assertFalse(picker.isShowing());
        repository.action.error(new ChatInfoError(ChatInfoError.Kind.ACCESS, 15, 0, ChatInfoError.Hint.ALREADY_LEFT));
        assertEquals(activity.getString(R.string.chat_info_invite_error_left),
                ((TextView) latest().findViewById(android.R.id.message)).getText().toString());
    }

    @Test public void emptyFriendListIsExplainedInsideThePicker() {
        open(PEER, false);
        deliver(ChatInfoFixtures.chat(false, false), ChatInfoFixtures.members(true));
        row(7).performClick();
        AlertDialog picker = latest();
        RecyclerView candidates = (RecyclerView) findRecycler(picker.getWindow().getDecorView());
        assertNotNull(candidates.getAdapter());
        assertEquals(0, candidates.getAdapter().getItemCount());
        assertNotNull(findText(picker.getWindow().getDecorView(), activity.getString(R.string.chat_info_pick_empty)));
    }

    private static View findRecycler(View view) {
        if (view instanceof RecyclerView) return view;
        if (view instanceof android.view.ViewGroup) {
            android.view.ViewGroup group = (android.view.ViewGroup) view;
            for (int index = 0; index < group.getChildCount(); index++) {
                View found = findRecycler(group.getChildAt(index));
                if (found != null) return found;
            }
        }
        return null;
    }

    private static View findText(View view, String text) {
        if (view instanceof TextView && text.contentEquals(((TextView) view).getText())) return view;
        if (view instanceof android.view.ViewGroup) {
            android.view.ViewGroup group = (android.view.ViewGroup) view;
            for (int index = 0; index < group.getChildCount(); index++) {
                View found = findText(group.getChildAt(index), text);
                if (found != null) return found;
            }
        }
        return null;
    }

    // ---- современная тема -----------------------------------------------------------------------

    @Test public void modernChatSplitsMembersAndMaterialsIntoTabs() {
        open(PEER, true);
        TabLayout tabs = activity.findViewById(R.id.chat_info_tabs);
        assertEquals(6, tabs.getTabCount());
        String[] expected = {activity.getString(R.string.chat_info_tab_members_short),
                activity.getString(R.string.chat_info_tab_photos_short), activity.getString(R.string.chat_info_tab_videos),
                activity.getString(R.string.chat_info_tab_links), activity.getString(R.string.chat_info_tab_files),
                activity.getString(R.string.chat_info_tab_music)};
        for (int index = 0; index < expected.length; index++)
            assertEquals(expected[index], tabs.getTabAt(index).getText().toString());
        deliver(ChatInfoFixtures.chat(false, false), ChatInfoFixtures.members(true));
        EditText name = activity.findViewById(R.id.chat_info_name);
        assertEquals("Synthetic room", name.getText().toString());
        assertTrue(name.isEnabled());
        TextView subtitle = activity.findViewById(R.id.chat_info_subtitle);
        assertTrue(subtitle.getText().toString().contains("5"));
        MenuBuilder menu = new MenuBuilder(activity);
        activity.onCreateOptionsMenu(menu);
        assertEquals(5, menu.size());
        assertTrue(activity.onOptionsItemSelected(menu.getItem(0)));
        assertEquals(1, activity.searchOpened);
    }

    @Test public void modernPrivateChatHasMaterialTabsOnly() {
        open(43L, true);
        TabLayout tabs = activity.findViewById(R.id.chat_info_tabs);
        assertEquals(5, tabs.getTabCount());
        assertEquals(activity.getString(R.string.chat_info_tab_photos_short), tabs.getTabAt(0).getText().toString());
        MenuBuilder menu = new MenuBuilder(activity);
        activity.onCreateOptionsMenu(menu);
        assertEquals(2, menu.size());
        activity.onPrepareOptionsMenu(menu);
        assertFalse(menu.getItem(1).isVisible());
        // В личной переписке у вложений те же репозиторий и экран, что и в беседе.
        assertSame(repository, activity.materialsRepository());
    }

    @Test public void modernFailureKeepsTheScreenAndShowsTheVkCode() {
        open(PEER, true);
        repository.info.error(new ChatInfoError(ChatInfoError.Kind.API, 6, 0));
        List<TextView> texts = new ArrayList<>();
        collectTexts(activity.findViewById(android.R.id.content), texts);
        boolean shown = false;
        for (TextView view : texts)
            if (activity.getString(R.string.chat_info_error_load_code, 6).contentEquals(view.getText())
                    && view.getVisibility() == View.VISIBLE) shown = true;
        assertTrue(shown);
    }

    private static void collectTexts(View view, List<TextView> into) {
        if (view instanceof TextView) into.add((TextView) view);
        if (view instanceof android.view.ViewGroup) {
            android.view.ViewGroup group = (android.view.ViewGroup) view;
            for (int index = 0; index < group.getChildCount(); index++) collectTexts(group.getChildAt(index), into);
        }
    }

    // ---- подмены ---------------------------------------------------------------------------------

    public static class TestActivity extends ChatInfoActivity {
        final FakeChatInfoRepository fake = new FakeChatInfoRepository();
        final List<Friend> friends = new ArrayList<>();
        int attachmentsOpened, searchOpened;

        @Override protected ChatInfoRepository createRepository() { return fake; }

        @Override protected FriendsRepository createFriendsRepository() {
            return new FriendsRepository() {
                @Override public Request load(Callback<List<Friend>> callback) {
                    callback.success(new ArrayList<>(friends));
                    return () -> { };
                }
                @Override public void close() { }
            };
        }

        @Override protected void openAttachments() { attachmentsOpened++; }
        @Override protected void openSearch() { searchOpened++; }

        boolean materialsRepositoryProbe() { return materialsRepository() == fake; }
    }
}
