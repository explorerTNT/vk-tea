package com.vktea.friends;

import static org.junit.Assert.*;
import static org.robolectric.Shadows.shadowOf;

import android.content.Context;
import android.os.Bundle;
import android.os.Looper;
import android.view.View;
import android.view.ViewGroup;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.TextView;

import androidx.annotation.NonNull;
import androidx.appcompat.app.AlertDialog;
import androidx.appcompat.app.AppCompatActivity;
import androidx.lifecycle.ViewModel;
import androidx.lifecycle.ViewModelProvider;
import androidx.recyclerview.widget.RecyclerView;

import com.google.android.material.tabs.TabLayout;
import com.vktea.R;
import com.vktea.auth.Session;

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

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;

/** Real fragment and dialog backed exclusively by controlled synthetic callbacks. */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 28, qualifiers = "w360dp-h800dp-mdpi")
@LooperMode(LooperMode.Mode.PAUSED)
public class FriendListsFragmentTest {
    private static FakeFriends friends;
    private static FakeRequests requests;
    private Context context;
    private ActivityController<Host> activity;

    @Before public void setup() {
        context = RuntimeEnvironment.getApplication();
        context.getSharedPreferences("session", Context.MODE_PRIVATE).edit().clear().commit();
        Session.save(context, "synthetic-session-a", "101");
        friends = new FakeFriends();
        requests = new FakeRequests();
        activity = Robolectric.buildActivity(Host.class).setup().visible();
        activity.get().getSupportFragmentManager().beginTransaction()
                .add(R.id.content, new TestFragment()).commitNow();
        settle();
        assertEquals(1, friends.all.size());
    }

    @After public void cleanup() {
        if (activity != null) activity.close();
        context.getSharedPreferences("session", Context.MODE_PRIVATE).edit().clear().commit();
        friends = null;
        requests = null;
    }

    @Test public void listSelectionFiltersFolderTogetherWithOnlineTabAndUnicodeSearch() {
        friends.all.get(0).success(Arrays.asList(friend(1, "Анна", false), friend(2, "Ёлка", true), friend(3, "Игорь", true)));
        settle();
        assertEquals(3, rows());

        view(R.id.friends_list_selector).performClick();
        settle();
        assertEquals(1, friends.catalog.size());
        assertNotNull(dialogText(activity.get().getString(R.string.friends_lists_loading)));
        assertEquals("Opening the selector keeps the current directory", 3, rows());
        friends.catalog.get(0).success(Arrays.asList(new FriendList(17, "Семья"), new FriendList(23, "Работа")));
        settle();
        assertNotNull(dialogText("Семья"));
        dialogText("Семья").performClick();
        settle();
        assertEquals(17, friends.folderIds.get(0).longValue());
        assertEquals(0, rows());
        friends.folders.get(0).success(Arrays.asList(friend(1, "Анна", false), friend(2, "Ёлка", true)));
        settle();
        assertEquals(2, rows());
        assertTrue(((TextView) view(R.id.friends_list_selector)).getText().toString().contains("Семья"));

        TabLayout tabs = (TabLayout) view(R.id.friends_tabs);
        tabs.selectTab(tabs.getTabAt(1));
        ((EditText) view(R.id.friends_search)).setText("елка");
        settle();
        assertEquals(1, rows());
        assertEquals(2, list().getAdapter().getItemId(0));
        assertEquals("елка", model().getCurrentState().query);
        assertTrue(model().getCurrentState().onlineOnly);

        view(R.id.friends_list_selector).performClick();
        settle();
        dialogText(activity.get().getString(R.string.friends_lists_all)).performClick();
        settle();
        assertEquals(FriendsViewModel.ALL_LISTS, model().getCurrentState().selectedListId);
        assertEquals("елка", model().getCurrentState().query);
        assertTrue(model().getCurrentState().onlineOnly);
        assertEquals(1, rows());
        assertEquals("Returning to the complete snapshot does not request it again", 1, friends.all.size());
    }

    @Test public void deniedListsDoNotEraseFriendsAndExplicitRetryCanRecover() {
        friends.all.get(0).success(Arrays.asList(friend(1, "Анна", true), friend(2, "Ёлка", false)));
        settle();
        view(R.id.friends_list_selector).performClick();
        settle();
        friends.catalog.get(0).error(new FriendsError(FriendsError.Kind.ACCESS));
        settle();
        assertEquals(2, rows());
        assertNotNull(dialogText(activity.get().getString(R.string.friends_lists_error_access)));
        assertNotNull(dialogText("✓  " + activity.get().getString(R.string.friends_lists_all)));
        dialogText(activity.get().getString(R.string.friends_retry)).performClick();
        settle();
        assertEquals(2, friends.catalog.size());
        friends.catalog.get(1).success(Collections.emptyList());
        settle();
        assertNotNull(dialogText(activity.get().getString(R.string.friends_lists_empty)));
        assertNull(dialogText(activity.get().getString(R.string.friends_lists_error_access)));
        assertEquals(2, rows());
    }

    @Test public void closingSelectorCancelsPendingCatalogAndReopeningStartsFreshRequest() {
        friends.all.get(0).success(Arrays.asList(friend(1, "Анна", true), friend(2, "Ёлка", false)));
        settle();
        view(R.id.friends_list_selector).performClick();
        settle();
        assertEquals(1, friends.catalog.size());
        assertTrue(model().getCurrentState().listsLoading);
        Pending<List<FriendList>> oldRequest = friends.catalog.get(0);

        android.app.Dialog dialog = ShadowDialog.getLatestDialog();
        assertNotNull(dialog);
        assertTrue(dialog.isShowing());
        dialog.cancel();
        settle();
        assertTrue("Closing the selector must cancel its outstanding request", oldRequest.canceled);
        assertFalse(model().getCurrentState().listsLoading);
        assertFalse(model().getCurrentState().listsLoaded);
        assertEquals(2, rows());

        view(R.id.friends_list_selector).performClick();
        settle();
        assertEquals(2, friends.catalog.size());
        assertTrue(model().getCurrentState().listsLoading);
        // A canceled transport can still invoke its callback; it must not win over the new request.
        oldRequest.success(Collections.singletonList(new FriendList(17, "Устаревший список")));
        settle();
        assertTrue(model().getCurrentState().listsLoading);
        assertTrue(model().getCurrentState().lists.isEmpty());
        assertNull(dialogText("Устаревший список"));
        friends.catalog.get(1).success(Collections.singletonList(new FriendList(23, "Свежий список")));
        settle();
        assertFalse(model().getCurrentState().listsLoading);
        assertTrue(model().getCurrentState().listsLoaded);
        assertNotNull(dialogText("Свежий список"));
        assertEquals(2, rows());
    }

    @Test public void rotationRetainsSelectedFolderQueryAndOnlineWithoutRefetching() {
        friends.all.get(0).success(Arrays.asList(friend(1, "Анна", false), friend(2, "Ёлка", true)));
        settle();
        selectFamily();
        friends.folders.get(0).success(Arrays.asList(friend(1, "Анна", false), friend(2, "Ёлка", true)));
        settle();
        ((TabLayout) view(R.id.friends_tabs)).selectTab(((TabLayout) view(R.id.friends_tabs)).getTabAt(1));
        ((EditText) view(R.id.friends_search)).setText("Елка");
        settle();
        assertEquals(1, rows());

        activity.recreate();
        settle();
        assertEquals(17, model().getCurrentState().selectedListId);
        assertEquals("Елка", ((EditText) view(R.id.friends_search)).getText().toString());
        assertEquals(1, ((TabLayout) view(R.id.friends_tabs)).getSelectedTabPosition());
        assertEquals(1, rows());
        assertEquals(2, list().getAdapter().getItemId(0));
        assertEquals(1, friends.all.size());
        assertEquals(1, friends.catalog.size());
        assertEquals(1, friends.folders.size());
    }

    @Test public void switchingAccountCancelsFolderAndRejectsLateRowsAndClicks() {
        friends.all.get(0).success(Arrays.asList(friend(1, "Анна", false), friend(2, "Ёлка", true)));
        settle();
        selectFamily();
        Friend oldFriend = friend(2, "Ёлка", true);
        friends.folders.get(0).success(Collections.singletonList(oldFriend));
        settle();
        FriendsAdapter adapter = (FriendsAdapter) list().getAdapter();
        FriendsAdapter.Holder oldHolder = adapter.onCreateViewHolder(list(), 0);
        adapter.onBindViewHolder(oldHolder, 0);

        model().refresh();
        Pending<List<Friend>> oldRequest = friends.folders.get(1);
        Session.save(context, "synthetic-session-b", "202");
        settle();
        assertTrue(oldRequest.canceled);
        assertEquals(FriendsViewModel.ALL_LISTS, model().getCurrentState().selectedListId);
        assertEquals(0, rows());
        oldRequest.success(Collections.singletonList(oldFriend));
        settle();
        assertEquals(0, rows());
        oldHolder.itemView.performClick();
        assertEquals(0, fragment().openedProfile);
        assertTrue("The replacement account starts its own request", friends.all.size() >= 2);
        friends.all.get(friends.all.size() - 1).success(Collections.singletonList(friend(5, "Новый", true)));
        settle();
        assertEquals(1, rows());
        assertEquals(5, list().getAdapter().getItemId(0));
        oldHolder.itemView.performClick();
        assertEquals(0, fragment().openedProfile);
    }

    @Test public void savedStateFromAnotherAccountDoesNotRestoreItsFolderOrSearch() {
        friends.all.get(0).success(Arrays.asList(friend(1, "Анна", false), friend(2, "Ёлка", true)));
        settle();
        selectFamily();
        friends.folders.get(0).success(Collections.singletonList(friend(2, "Ёлка", true)));
        settle();
        ((TabLayout) view(R.id.friends_tabs)).selectTab(((TabLayout) view(R.id.friends_tabs)).getTabAt(1));
        ((EditText) view(R.id.friends_search)).setText("Елка");
        settle();

        androidx.fragment.app.FragmentManager manager = activity.get().getSupportFragmentManager();
        androidx.fragment.app.Fragment.SavedState oldState = manager.saveFragmentInstanceState(fragment());
        assertNotNull(oldState);
        manager.beginTransaction().remove(fragment()).commitNow();
        Session.save(context, "synthetic-session-b", "202");
        shadowOf(Looper.getMainLooper()).idle();
        TestFragment restored = new TestFragment();
        restored.setInitialSavedState(oldState);
        manager.beginTransaction().add(R.id.content, restored).commitNow();
        settle();

        assertEquals(FriendsViewModel.ALL_LISTS, model().getCurrentState().selectedListId);
        assertEquals("", ((EditText) view(R.id.friends_search)).getText().toString());
        assertEquals(0, ((TabLayout) view(R.id.friends_tabs)).getSelectedTabPosition());
        assertEquals("The old folder must not be fetched under the replacement account", 1, friends.folders.size());
        assertEquals(0, rows());
        assertTrue(friends.all.size() >= 2);
    }

    @Test public void zeroIdIsAnActualFolderAndRestoresAfterNewFragmentInstance() {
        friends.all.get(0).success(Arrays.asList(friend(1, "Анна", false), friend(2, "Ёлка", true)));
        settle();
        view(R.id.friends_list_selector).performClick();
        settle();
        friends.catalog.get(0).success(Collections.singletonList(new FriendList(0, "Близкие")));
        settle();
        assertNotNull("VK list ID 0 must be selectable", dialogText("Близкие"));
        dialogText("Близкие").performClick();
        settle();
        assertEquals(0, model().getCurrentState().selectedListId);
        assertEquals(0, friends.folderIds.get(0).longValue());
        friends.folders.get(0).success(Collections.singletonList(friend(2, "Ёлка", true)));
        settle();
        assertEquals(1, rows());
        ((TabLayout) view(R.id.friends_tabs)).selectTab(((TabLayout) view(R.id.friends_tabs)).getTabAt(1));
        ((EditText) view(R.id.friends_search)).setText("елка");
        settle();

        androidx.fragment.app.FragmentManager manager = activity.get().getSupportFragmentManager();
        androidx.fragment.app.Fragment.SavedState saved = manager.saveFragmentInstanceState(fragment());
        assertNotNull(saved);
        manager.beginTransaction().remove(fragment()).commitNow();
        TestFragment restored = new TestFragment();
        restored.setInitialSavedState(saved);
        manager.beginTransaction().add(R.id.content, restored).commitNow();
        settle();

        assertEquals("ID 0 must not turn into the all-friends sentinel", 0, model().getCurrentState().selectedListId);
        assertEquals("елка", ((EditText) view(R.id.friends_search)).getText().toString());
        assertEquals(1, ((TabLayout) view(R.id.friends_tabs)).getSelectedTabPosition());
        assertEquals("A fresh model must reload the selected VK folder", 2, friends.folderIds.size());
        assertEquals(0, friends.folderIds.get(1).longValue());
        friends.folders.get(1).success(Collections.singletonList(friend(2, "Ёлка", true)));
        settle();
        assertEquals(1, rows());
        assertEquals(2, list().getAdapter().getItemId(0));
    }

    private void selectFamily() {
        view(R.id.friends_list_selector).performClick();
        settle();
        friends.catalog.get(friends.catalog.size() - 1).success(Collections.singletonList(new FriendList(17, "Семья")));
        settle();
        assertNotNull(dialogText("Семья"));
        dialogText("Семья").performClick();
        settle();
    }

    private TextView dialogText(String text) {
        android.app.Dialog dialog = ShadowDialog.getLatestDialog();
        return dialog == null || !dialog.isShowing() ? null : findText(dialog.getWindow().getDecorView(), text);
    }

    private static TextView findText(View view, String text) {
        if (view instanceof TextView && text.contentEquals(((TextView) view).getText())) return (TextView) view;
        if (view instanceof ViewGroup) {
            ViewGroup group = (ViewGroup) view;
            for (int i = 0; i < group.getChildCount(); i++) {
                TextView found = findText(group.getChildAt(i), text);
                if (found != null) return found;
            }
        }
        return null;
    }

    private static Friend friend(long id, String first, boolean online) {
        return new Friend(id, first, "Тест", "", online, false, 0, 0, "");
    }
    private TestFragment fragment() { return (TestFragment) activity.get().getSupportFragmentManager().findFragmentById(R.id.content); }
    private FriendsViewModel model() { return new ViewModelProvider(fragment()).get(FriendsViewModel.class); }
    private View view(int id) { return fragment().requireView().findViewById(id); }
    private RecyclerView list() { return (RecyclerView) view(R.id.friends_list); }
    private int rows() { return list().getAdapter().getItemCount(); }
    private void settle() {
        for (int i = 0; i < 2; i++) {
            View decor = activity.get().getWindow().getDecorView();
            decor.measure(View.MeasureSpec.makeMeasureSpec(360, View.MeasureSpec.EXACTLY),
                    View.MeasureSpec.makeMeasureSpec(800, View.MeasureSpec.EXACTLY));
            decor.layout(0, 0, 360, 800);
            shadowOf(Looper.getMainLooper()).idle();
        }
    }

    public static class Host extends AppCompatActivity {
        @Override protected void onCreate(Bundle state) {
            setTheme(R.style.Theme_VKTea);
            super.onCreate(state);
            FrameLayout content = new FrameLayout(this);
            content.setId(R.id.content);
            setContentView(content);
        }
    }

    public static class TestFragment extends FriendsFragment {
        long openedProfile;
        @Override protected ViewModelProvider.Factory createModelFactory() {
            return new ViewModelProvider.Factory() {
                @NonNull @Override public <T extends ViewModel> T create(@NonNull Class<T> type) {
                    return type.cast(new FriendsViewModel(requireContext(), friends, null));
                }
            };
        }
        @Override protected ViewModelProvider.Factory createRequestsModelFactory() {
            return new ViewModelProvider.Factory() {
                @NonNull @Override public <T extends ViewModel> T create(@NonNull Class<T> type) {
                    return type.cast(new FriendRequestsViewModel(requireContext(), requests));
                }
            };
        }
        @Override protected void navigateToProfile(Friend friend) { openedProfile = friend.id; }
    }

    static final class Pending<T> implements FriendsRepository.Request {
        final FriendsRepository.Callback<T> callback;
        boolean canceled;
        Pending(FriendsRepository.Callback<T> callback) { this.callback = callback; }
        @Override public void cancel() { canceled = true; }
        void success(T result) { callback.success(result); }
        void error(FriendsError error) { callback.error(error); }
    }

    static final class FakeFriends implements FriendsRepository {
        final List<Pending<List<Friend>>> all = new ArrayList<>();
        final List<Pending<List<FriendList>>> catalog = new ArrayList<>();
        final List<Pending<List<Friend>>> folders = new ArrayList<>();
        final List<Long> folderIds = new ArrayList<>();
        @Override public Request load(Callback<List<Friend>> callback) {
            Pending<List<Friend>> pending = new Pending<>(callback); all.add(pending); return pending;
        }
        @Override public Request loadLists(Callback<List<FriendList>> callback) {
            Pending<List<FriendList>> pending = new Pending<>(callback); catalog.add(pending); return pending;
        }
        @Override public Request loadList(long id, Callback<List<Friend>> callback) {
            Pending<List<Friend>> pending = new Pending<>(callback); folderIds.add(id); folders.add(pending); return pending;
        }
        @Override public void close() { }
    }

    static final class FakeRequests implements FriendRequestsRepository {
        @Override public FriendsRepository.Request load(int offset, Callback callback) {
            callback.success(new Page(Collections.emptyList(), 0, 0));
            return () -> { };
        }
        @Override public void close() { }
    }
}
