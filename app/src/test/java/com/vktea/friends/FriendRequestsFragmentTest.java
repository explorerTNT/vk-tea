package com.vktea.friends;

import static org.junit.Assert.*;
import static org.robolectric.Shadows.shadowOf;
import android.content.Context;
import android.os.Bundle;
import android.os.Looper;
import android.view.View;
import android.widget.FrameLayout;
import androidx.annotation.NonNull;
import androidx.appcompat.app.AppCompatActivity;
import androidx.lifecycle.ViewModel;
import androidx.lifecycle.ViewModelProvider;
import androidx.recyclerview.widget.RecyclerView;
import com.google.android.material.tabs.TabLayout;
import com.vktea.R;
import com.vktea.auth.Session;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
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

/** Real friend screen using synthetic data, no VK network or account. */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 28, qualifiers = "w360dp-h800dp-mdpi")
@LooperMode(LooperMode.Mode.PAUSED)
public class FriendRequestsFragmentTest {
    static FakeRequests requests;
    static FriendsFragmentTest.FakeRepository friends;
    private Context context;
    private ActivityController<FriendsFragmentTest.Host> activity;

    @Before public void setup() {
        context = RuntimeEnvironment.getApplication();
        context.getSharedPreferences("session", Context.MODE_PRIVATE).edit().clear().commit();
        Session.save(context, "synthetic-token", "101");
        requests = new FakeRequests(); friends = new FriendsFragmentTest.FakeRepository();
        activity = Robolectric.buildActivity(FriendsFragmentTest.Host.class).setup().visible();
        activity.get().getSupportFragmentManager().beginTransaction().add(R.id.content, new TestFragment()).commitNow();
        settle();
    }
    @After public void cleanup() {
        activity.close();
        context.getSharedPreferences("session", Context.MODE_PRIVATE).edit().clear().commit();
        requests = null; friends = null;
    }
    @Test public void requestsLoadOnlyOnTabOpenShowProfilesAndPageExplicitly() {
        assertEquals(0, requests.offsets.size());
        TabLayout tabs = (TabLayout) view(R.id.friends_tabs);
        tabs.selectTab(tabs.getTabAt(2));
        assertEquals(Collections.singletonList(0), requests.offsets);
        requests.callbacks.get(0).success(new FriendRequestsRepository.Page(Collections.singletonList(friend(42)), 2, 1));
        settle();
        assertEquals(View.GONE, view(R.id.friends_search_row).getVisibility());
        assertEquals(View.VISIBLE, view(R.id.friends_requests_more).getVisibility());
        RecyclerView list = (RecyclerView) view(R.id.friends_list);
        FriendsAdapter adapter = (FriendsAdapter) list.getAdapter();
        FriendsAdapter.Holder holder = adapter.onCreateViewHolder(new FrameLayout(activity.get()), 0);
        adapter.onBindViewHolder(holder, 0);
        assertEquals(View.VISIBLE, holder.message.getVisibility());
        assertEquals("Входящая заявка", holder.status.getText().toString());
        holder.itemView.performClick(); assertEquals(42, fragment().openedId);
        view(R.id.friends_requests_more).performClick();
        assertEquals(2, requests.offsets.size()); assertEquals(Integer.valueOf(1), requests.offsets.get(1));
        requests.callbacks.get(1).success(new FriendRequestsRepository.Page(Collections.singletonList(friend(43)), 2, 1));
        assertEquals(2, adapter.getItemCount());
        assertEquals(View.GONE, view(R.id.friends_requests_more).getVisibility());
    }
    @Test public void responseRequiresConfirmationAndKeepsRequestUntilServerResult() {
        TabLayout tabs = (TabLayout) view(R.id.friends_tabs);
        tabs.selectTab(tabs.getTabAt(2));
        Friend row = friend(42);
        requests.callbacks.get(0).success(new FriendRequestsRepository.Page(Collections.singletonList(row), 1, 1));
        RecyclerView list = (RecyclerView) view(R.id.friends_list);
        FriendsAdapter adapter = (FriendsAdapter) list.getAdapter();
        fragment().confirmRequest(row, true);
        assertEquals(0, requests.actionCount);
        androidx.appcompat.app.AlertDialog dialog = (androidx.appcompat.app.AlertDialog) org.robolectric.shadows.ShadowDialog.getLatestDialog();
        dialog.getButton(android.content.DialogInterface.BUTTON_POSITIVE).performClick();
        shadowOf(Looper.getMainLooper()).idle();
        assertEquals(1, requests.actionCount);
        assertEquals(42, requests.actionUser);
        assertTrue(requests.actionAccept);
        assertEquals(1, adapter.getItemCount());
    }
    @Test public void staleConfirmationCannotChangeNewAccount() {
        TabLayout tabs = (TabLayout) view(R.id.friends_tabs);
        tabs.selectTab(tabs.getTabAt(2));
        Friend row = friend(42);
        requests.callbacks.get(0).success(new FriendRequestsRepository.Page(Collections.singletonList(row), 1, 1));
        fragment().confirmRequest(row, false);
        androidx.appcompat.app.AlertDialog dialog = (androidx.appcompat.app.AlertDialog) org.robolectric.shadows.ShadowDialog.getLatestDialog();
        Session.save(context, "new-synthetic-token", "202");
        dialog.getButton(android.content.DialogInterface.BUTTON_POSITIVE).performClick();
        shadowOf(Looper.getMainLooper()).idle();
        assertEquals(0, requests.actionCount);
    }
    @Test public void accountChangeImmediatelyClearsRowsAndLateOldPageIsIgnored() {
        TabLayout tabs = (TabLayout) view(R.id.friends_tabs);
        tabs.selectTab(tabs.getTabAt(2));
        requests.callbacks.get(0).success(new FriendRequestsRepository.Page(Collections.singletonList(friend(42)), 2, 1));
        RecyclerView list = (RecyclerView) view(R.id.friends_list);
        FriendsAdapter adapter = (FriendsAdapter) list.getAdapter();
        FriendsAdapter.Holder oldHolder = adapter.onCreateViewHolder(new FrameLayout(activity.get()), 0);
        adapter.onBindViewHolder(oldHolder, 0);
        view(R.id.friends_requests_more).performClick();
        FriendRequestsRepository.Callback old = requests.callbacks.get(1);
        Session.save(context, "second-synthetic-token", "202");
        shadowOf(Looper.getMainLooper()).idle();
        assertEquals(0, ((RecyclerView) view(R.id.friends_list)).getAdapter().getItemCount());
        oldHolder.itemView.performClick();
        assertEquals(0, fragment().openedId);
        old.success(new FriendRequestsRepository.Page(Collections.singletonList(friend(43)), 2, 1));
        assertEquals(0, ((RecyclerView) view(R.id.friends_list)).getAdapter().getItemCount());
        assertTrue(requests.offsets.size() >= 3);
        requests.callbacks.get(2).success(new FriendRequestsRepository.Page(Collections.singletonList(friend(42)), 1, 1));
        oldHolder.itemView.performClick();
        assertEquals(0, fragment().openedId);
        FriendsAdapter.Holder currentHolder = adapter.onCreateViewHolder(new FrameLayout(activity.get()), 0);
        adapter.onBindViewHolder(currentHolder, 0);
        currentHolder.itemView.performClick();
        assertEquals(42, fragment().openedId);
    }
    private static Friend friend(long id) { return new Friend(id, "Synthetic", "User", "", false, false, 0, 0, ""); }
    private TestFragment fragment() { return (TestFragment) activity.get().getSupportFragmentManager().findFragmentById(R.id.content); }
    private View view(int id) { return fragment().requireView().findViewById(id); }
    private void settle() {
        for (int i = 0; i < 2; i++) {
            View decor = activity.get().getWindow().getDecorView();
            decor.measure(View.MeasureSpec.makeMeasureSpec(360, View.MeasureSpec.EXACTLY), View.MeasureSpec.makeMeasureSpec(800, View.MeasureSpec.EXACTLY));
            decor.layout(0, 0, 360, 800); shadowOf(Looper.getMainLooper()).idle();
        }
    }
    public static class TestFragment extends FriendsFragment {
        long openedId;
        @Override protected ViewModelProvider.Factory createModelFactory() {
            return new ViewModelProvider.Factory() {
                @NonNull @Override public <T extends ViewModel> T create(@NonNull Class<T> type) { return type.cast(new FriendsViewModel(friends)); }
            };
        }
        @Override protected ViewModelProvider.Factory createRequestsModelFactory() {
            return new ViewModelProvider.Factory() {
                @NonNull @Override public <T extends ViewModel> T create(@NonNull Class<T> type) {
                    return type.cast(new FriendRequestsViewModel(requireContext(), requests));
                }
            };
        }
        @Override protected void navigateToProfile(Friend friend) { openedId = friend.id; }
    }
    static final class FakeRequests implements FriendRequestsRepository {
        final List<Integer> offsets = new ArrayList<>();
        final List<Callback> callbacks = new ArrayList<>();
        int actionCount; long actionUser; boolean actionAccept;
        @Override public FriendsRepository.Request load(int offset, Callback callback) {
            offsets.add(offset); callbacks.add(callback); return () -> { };
        }
        @Override public FriendsRepository.Request respond(long id, boolean accept, ActionCallback callback) {
            actionCount++; actionUser = id; actionAccept = accept; return () -> { };
        }
        @Override public void close() { }
    }
}
