package com.vktea.msg;

import static org.junit.Assert.*;

import android.os.Bundle;
import android.widget.FrameLayout;

import androidx.appcompat.app.AppCompatActivity;
import androidx.recyclerview.widget.RecyclerView;
import androidx.swiperefreshlayout.widget.SwipeRefreshLayout;

import com.vktea.R;
import com.vktea.api.VKApi;
import com.vktea.auth.Session;

import org.json.JSONObject;
import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.Robolectric;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.android.controller.ActivityController;
import org.robolectric.annotation.Config;
import org.robolectric.annotation.LooperMode;

import java.util.ArrayList;
import java.util.List;

/** The actual fragment binds synthetic responses; every network operation is replaced. */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 28)
@LooperMode(LooperMode.Mode.PAUSED)
public class DialogsFragmentTest {
    private ActivityController<Host> controller;
    private OfflineDialogs fragment;
    private DialogsAdapter adapter;

    @Before public void open() {
        Session.save(org.robolectric.RuntimeEnvironment.getApplication(), "synthetic-token", "101");
        controller = Robolectric.buildActivity(Host.class).setup();
        fragment = controller.get().fragment;
        RecyclerView list = fragment.requireView().findViewById(R.id.dialogs_list);
        adapter = (DialogsAdapter) list.getAdapter();
    }

    @After public void close() { controller.close(); Session.clear(org.robolectric.RuntimeEnvironment.getApplication()); }

    @Test public void hydratesPeopleAndCommunitiesSeparatelyEvenWithKnownTitles() throws Exception {
        fragment.dialogs.get(0).success(history());
        assertEquals("42", fragment.userIds.get(0));
        assertEquals("8", fragment.groupIds.get(0));
        assertEquals(3, adapter.items().size());
        assertEquals(2_000_000_007L, adapter.items().get(1).peerId);
        fragment.users.get(0).success(json("{\"response\":[{\"id\":42,\"first_name\":\"Synthetic\","
                + "\"last_name\":\"Peer\",\"photo_200\":\"\",\"photo_100\":\"file:///synthetic-user.png\"}]}"));
        fragment.groups.get(0).success(json("{\"response\":[{\"id\":8,\"name\":\"Synthetic community\","
                + "\"photo_200\":\"file:///synthetic-group.png\"}]}"));
        assertEquals("Synthetic Peer", adapter.items().get(0).title);
        assertEquals("file:///synthetic-user.png", adapter.items().get(0).photo);
        assertEquals("file:///synthetic-room.png", adapter.items().get(1).photo);
        assertEquals("file:///synthetic-group.png", adapter.items().get(2).photo);
    }

    @Test public void lateOldMetadataCannotOverwriteAvatarsAfterRefresh() throws Exception {
        fragment.dialogs.get(0).success(history());
        VKApi.Callback oldUsers = fragment.users.get(0);
        VKApi.Callback oldGroups = fragment.groups.get(0);
        fragment.load();
        fragment.dialogs.get(1).success(history());
        fragment.users.get(1).success(json("{\"response\":[{\"id\":42,\"photo_200\":\"file:///new-user.png\"}]}"));
        fragment.groups.get(1).success(json("{\"response\":{\"groups\":[{\"id\":8,"
                + "\"name\":\"New community\",\"photo_200\":\"file:///new-group.png\"}]}}"));
        oldUsers.success(json("{\"response\":[{\"id\":42,\"photo_200\":\"file:///old-user.png\"}]}"));
        oldGroups.success(json("{\"response\":[{\"id\":8,\"photo_200\":\"file:///old-group.png\"}]}"));
        assertEquals("file:///new-user.png", adapter.items().get(0).photo);
        assertEquals("file:///new-group.png", adapter.items().get(2).photo);
    }

    @Test public void lateHistoryDoesNotReplaceCurrentRowsOrFinishCurrentRefresh() throws Exception {
        VKApi.Callback oldHistory = fragment.dialogs.get(0);
        fragment.load();
        oldHistory.success(history());
        SwipeRefreshLayout refresh = fragment.requireView().findViewById(R.id.dialogs_refresh);
        assertTrue(refresh.isRefreshing());
        assertEquals(0, adapter.getItemCount());
        fragment.dialogs.get(1).success(history());
        assertFalse(refresh.isRefreshing());
        assertEquals(3, adapter.getItemCount());
    }

    @Test public void destroyingViewIgnoresHistoryAndAvatarCallbacks() throws Exception {
        fragment.dialogs.get(0).success(history());
        VKApi.Callback users = fragment.users.get(0);
        VKApi.Callback groups = fragment.groups.get(0);
        VKApi.Callback history = fragment.dialogs.get(0);
        controller.get().getSupportFragmentManager().beginTransaction().remove(fragment).commitNow();
        users.success(json("{\"response\":[{\"id\":42,\"photo_100\":\"file:///late.png\"}]}"));
        groups.error(new Exception("Synthetic transport detail"));
        history.success(json("{\"response\":{\"items\":[]}}"));
        assertEquals(3, adapter.getItemCount());
        assertEquals("", adapter.items().get(0).photo);
        assertEquals(1, fragment.users.size());
    }

    @Test public void liveBurstDuringSlowLoadIsCoalescedAndThenRefreshed() throws Exception {
        fragment.onLiveMessagesChanged();
        fragment.onLiveMessagesChanged();
        assertEquals(1, fragment.dialogs.size());
        fragment.dialogs.get(0).success(history());
        assertEquals(2, fragment.dialogs.size());
        fragment.dialogs.get(1).success(history());
        assertEquals(3, adapter.getItemCount());
        assertFalse(((SwipeRefreshLayout) fragment.requireView().findViewById(R.id.dialogs_refresh)).isRefreshing());
    }

    @Test public void cachedRowsAreLabeledAndCannotOpenOrMutateConversations() {
        fragment.store.complete(new DialogsSnapshotStore.Snapshot(java.util.Collections.singletonList(
                new Dialog(42, "Cached peer", "", "", 0, false)), fragment.clock));
        assertEquals(1, adapter.getItemCount());
        assertEquals(android.view.View.VISIBLE, fragment.requireView().findViewById(R.id.dialogs_offline_notice).getVisibility());
        RecyclerView list = fragment.requireView().findViewById(R.id.dialogs_list);
        DialogsAdapter.DialogViewHolder holder = adapter.onCreateViewHolder(list, 0);
        adapter.onBindViewHolder(holder, 0);
        assertFalse(holder.itemView.hasOnClickListeners());
        assertFalse(holder.itemView.isLongClickable());
        assertEquals(android.view.View.GONE, holder.time.getVisibility());
        assertEquals(android.view.View.GONE, holder.unread.getVisibility());
    }

    @Test public void networkFailureSanitizesAndMarksExistingLiveRows() throws Exception {
        fragment.dialogs.get(0).success(json("{\"response\":{\"items\":[{\"message\":{\"user_id\":42,\"title\":\"Peer\",\"text\":\"private preview\",\"date\":123,\"read_state\":0}}]}}"));
        assertEquals("private preview", adapter.items().get(0).excerpt);
        fragment.load();
        fragment.dialogs.get(1).error(new Exception());
        Dialog stale = adapter.items().get(0);
        assertEquals("", stale.excerpt); assertEquals("", stale.photo); assertEquals(0, stale.date); assertFalse(stale.unread);
        assertEquals(android.view.View.VISIBLE, fragment.requireView().findViewById(R.id.dialogs_offline_notice).getVisibility());
        RecyclerView list = fragment.requireView().findViewById(R.id.dialogs_list);
        DialogsAdapter.DialogViewHolder holder = adapter.onCreateViewHolder(list, 0);
        adapter.onBindViewHolder(holder, 0);
        assertFalse(holder.itemView.hasOnClickListeners());
    }

    @Test public void delayedCacheNeverReplacesFreshResults() throws Exception {
        fragment.dialogs.get(0).success(history());
        fragment.store.complete(new DialogsSnapshotStore.Snapshot(java.util.Collections.singletonList(
                new Dialog(999, "Old", "", "", 0, false)), fragment.clock));
        assertEquals(42, adapter.items().get(0).peerId);
        assertEquals(android.view.View.GONE, fragment.requireView().findViewById(R.id.dialogs_offline_notice).getVisibility());
    }

    @Test public void previouslyBoundLiveHolderCannotOpenAfterNetworkFailureBeforeRebind() throws Exception {
        fragment.dialogs.get(0).success(history());
        RecyclerView list = fragment.requireView().findViewById(R.id.dialogs_list);
        DialogsAdapter.DialogViewHolder holder = adapter.onCreateViewHolder(list, 0);
        adapter.onBindViewHolder(holder, 0);
        fragment.load(); fragment.dialogs.get(1).error(new Exception());
        holder.itemView.performClick();
        assertNull(org.robolectric.Shadows.shadowOf(controller.get()).getNextStartedActivity());
        assertTrue(holder.itemView.performLongClick());
    }

    @Test public void oldInMemorySnapshotExpiresWhileScreenRemainsOpen() throws Exception {
        fragment.dialogs.get(0).success(history());
        fragment.clock += DialogsDiskCache.TTL_MS + 1;
        fragment.load();
        assertEquals(0, adapter.getItemCount());
        fragment.dialogs.get(1).error(new Exception());
        assertEquals(0, adapter.getItemCount());
        android.widget.TextView notice = fragment.requireView().findViewById(R.id.dialogs_offline_notice);
        assertEquals(android.view.View.VISIBLE, notice.getVisibility());
        assertEquals(fragment.getString(R.string.dialogs_offline_unavailable), notice.getText().toString());
    }

    @Test public void clockRollbackInvalidatesInMemorySnapshot() throws Exception {
        fragment.dialogs.get(0).success(history());
        fragment.clock--;
        fragment.load(); fragment.dialogs.get(1).error(new Exception());
        assertEquals(0, adapter.getItemCount());
    }

    @Test public void validEmptySnapshotStillShowsOfflineNotice() throws Exception {
        fragment.dialogs.get(0).success(json("{\"response\":{\"items\":[]}}"));
        fragment.load(); fragment.dialogs.get(1).error(new Exception());
        assertEquals(0, adapter.getItemCount());
        android.widget.TextView notice = fragment.requireView().findViewById(R.id.dialogs_offline_notice);
        assertEquals(android.view.View.VISIBLE, notice.getVisibility());
        assertEquals(fragment.getString(R.string.dialogs_offline_notice), notice.getText().toString());
    }

    @Test public void peerHydrationDoesNotExtendSnapshotAge() throws Exception {
        fragment.dialogs.get(0).success(history());
        long savedAt = fragment.store.savedAt;
        fragment.clock += 10_000;
        fragment.users.get(0).success(json("{\"response\":[{\"id\":42,\"first_name\":\"Synthetic\"}]}"));
        assertEquals(savedAt, fragment.store.savedAt);
    }

    private static JSONObject history() throws Exception {
        return json("{\"response\":{\"items\":["
                + "{\"message\":{\"user_id\":42,\"title\":\"Already known name\"}},"
                + "{\"message\":{\"chat_id\":7,\"user_id\":7001,\"title\":\"Synthetic room\","
                + "\"photo_100\":\"file:///synthetic-room.png\"}},"
                + "{\"message\":{\"user_id\":-8,\"title\":\"Known community\"}}]}}");
    }
    private static JSONObject json(String value) throws Exception { return new JSONObject(value); }

    public static class Host extends AppCompatActivity {
        OfflineDialogs fragment;
        @Override protected void onCreate(Bundle state) {
            super.onCreate(state);
            FrameLayout content = new FrameLayout(this);
            content.setId(R.id.content);
            setContentView(content);
            fragment = new OfflineDialogs();
            getSupportFragmentManager().beginTransaction().replace(R.id.content, fragment).commitNow();
        }
    }

    public static class OfflineDialogs extends DialogsFragment {
        long clock = System.currentTimeMillis();
        @Override protected long nowMillis() { return clock; }
        final TestStore store = new TestStore();
        @Override protected DialogsSnapshotStore createSnapshotStore() { return store; }
        @Override protected void subscribeLiveUpdates() { }
        @Override protected void unsubscribeLiveUpdates() { }
        final List<VKApi.Callback> dialogs = new ArrayList<>();
        final List<VKApi.Callback> users = new ArrayList<>();
        final List<VKApi.Callback> groups = new ArrayList<>();
        final List<String> userIds = new ArrayList<>();
        final List<String> groupIds = new ArrayList<>();
        @Override protected void requestDialogs(VKApi.Callback callback) { dialogs.add(callback); }
        @Override protected void requestUsers(String ids, VKApi.Callback callback) { userIds.add(ids); users.add(callback); }
        @Override protected void requestGroups(String ids, VKApi.Callback callback) { groupIds.add(ids); groups.add(callback); }
    }
    static class TestStore implements DialogsSnapshotStore {
        Callback callback;
        long savedAt;
        @Override public void read(String account, long generation, Callback callback) { this.callback = callback; }
        void complete(Snapshot snapshot) { callback.loaded(snapshot); }
        @Override public void write(String account, long generation, List<Dialog> dialogs, long savedAt) { this.savedAt = savedAt; }
        @Override public void invalidate(String account, long generation) { }
        @Override public void close() { }
    }
}
