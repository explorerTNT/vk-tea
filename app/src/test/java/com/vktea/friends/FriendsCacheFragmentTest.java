package com.vktea.friends;

import static org.junit.Assert.*;
import static org.robolectric.Shadows.shadowOf;
import android.content.Context;
import android.os.Bundle;
import android.os.Looper;
import android.view.View;
import android.widget.FrameLayout;
import android.widget.TextView;
import androidx.annotation.NonNull;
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

@RunWith(RobolectricTestRunner.class)
@Config(sdk = 28, qualifiers = "w360dp-h800dp-mdpi")
@LooperMode(LooperMode.Mode.PAUSED)
public class FriendsCacheFragmentTest {
    static FakeRepository repository;
    static FakeStore store;
    private Context context;
    private ActivityController<FriendsFragmentTest.Host> activity;
    @Before public void setup() {
        context = RuntimeEnvironment.getApplication();
        context.getSharedPreferences("session", Context.MODE_PRIVATE).edit().clear().commit();
        Session.save(context, "synthetic-token", "101");
        repository = new FakeRepository(); store = new FakeStore();
        activity = Robolectric.buildActivity(FriendsFragmentTest.Host.class).setup().visible();
        activity.get().getSupportFragmentManager().beginTransaction().add(R.id.content, new TestFragment()).commitNow();
        settle();
    }
    @After public void cleanup() {
        activity.close();
        context.getSharedPreferences("session", Context.MODE_PRIVATE).edit().clear().commit();
        repository = null; store = null;
    }
    @Test public void cachedRowsHaveNoticeAndNoOnlineClaims() {
        store.callbacks.get(0).loaded(new FriendsSnapshotStore.Snapshot(Collections.singletonList(friend(42)), 100));
        repository.callbacks.get(0).error(new FriendsError(FriendsError.Kind.NETWORK));
        settle();
        assertEquals(View.VISIBLE, view(R.id.friends_cache_notice).getVisibility());
        assertTrue(((TextView) view(R.id.friends_cache_notice)).getText().toString().contains("Копия от"));
        TabLayout tabs = (TabLayout) view(R.id.friends_tabs);
        assertEquals(context.getString(R.string.friends_online_unavailable), tabs.getTabAt(1).getText());
        RecyclerView list = (RecyclerView) view(R.id.friends_list);
        FriendsAdapter adapter = (FriendsAdapter) list.getAdapter();
        FriendsAdapter.Holder holder = adapter.onCreateViewHolder(new FrameLayout(activity.get()), 0);
        adapter.onBindViewHolder(holder, 0);
        assertEquals(View.GONE, holder.online.getVisibility());
        assertEquals(context.getString(R.string.friends_cache_presence_unknown), holder.status.getText());
        tabs.selectTab(tabs.getTabAt(1));
        assertEquals(0, tabs.getSelectedTabPosition());
    }
    @Test public void sessionSwitchClearsSnapshotAndOldHolderCannotOpenProfile() {
        store.callbacks.get(0).loaded(new FriendsSnapshotStore.Snapshot(Collections.singletonList(friend(42)), 100));
        RecyclerView list = (RecyclerView) view(R.id.friends_list);
        FriendsAdapter adapter = (FriendsAdapter) list.getAdapter();
        FriendsAdapter.Holder old = adapter.onCreateViewHolder(new FrameLayout(activity.get()), 0);
        adapter.onBindViewHolder(old, 0);
        Session.save(context, "second-synthetic-token", "202");
        shadowOf(Looper.getMainLooper()).idle();
        assertEquals(0, adapter.getItemCount());
        old.itemView.performClick(); assertEquals(0, fragment().openedId);
        repository.callbacks.get(0).success(Collections.singletonList(friend(43)));
        assertEquals(0, adapter.getItemCount());
    }
    private static Friend friend(long id) { return new Friend(id, "Synthetic", "User", "", true, false, 0, 0, ""); }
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
                @NonNull @Override public <T extends ViewModel> T create(@NonNull Class<T> type) {
                    return type.cast(new FriendsViewModel(requireContext(), repository, store));
                }
            };
        }
        @Override protected void navigateToProfile(Friend friend) { openedId = friend.id; }
    }
    static final class FakeRepository implements FriendsRepository {
        final List<Callback<List<Friend>>> callbacks = new ArrayList<>();
        @Override public Request load(Callback<List<Friend>> callback) { callbacks.add(callback); return () -> { }; }
        @Override public void close() { }
    }
    static final class FakeStore implements FriendsSnapshotStore {
        final List<Callback> callbacks = new ArrayList<>();
        @Override public void read(String account, long generation, Callback callback) { callbacks.add(callback); }
        @Override public void write(String account, long generation, List<Friend> friends) { }
        @Override public void invalidate(String account, long generation) { }
        @Override public void close() { }
    }
}
