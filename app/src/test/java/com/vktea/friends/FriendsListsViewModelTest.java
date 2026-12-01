package com.vktea.friends;

import static org.junit.Assert.*;

import android.content.Context;
import com.vktea.auth.Session;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.annotation.Config;
import org.robolectric.annotation.LooperMode;

/** Local, held callbacks only; no real VK requests or accounts. */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 28)
@LooperMode(LooperMode.Mode.PAUSED)
public class FriendsListsViewModelTest {
    private FakeRepository repository;
    private FriendsViewModel model;

    @Before public void setup() { repository = new FakeRepository(); model = new FriendsViewModel(repository); }
    @After public void cleanup() { model.onCleared(); }
    private FriendsViewModel.State state() { return model.getCurrentState(); }

    @Test public void zeroIsARealFolderAndDoesNotMeanAllFriends() {
        assertEquals(FriendsViewModel.ALL_LISTS, state().selectedListId);
        model.ensureLoaded();
        repository.all.get(0).success(Collections.singletonList(friend(1, "Все", true)));
        model.ensureListsLoaded();
        repository.catalogs.get(0).success(Collections.singletonList(new FriendList(0, "Нулевой")));
        assertEquals(1, state().lists.size()); assertEquals(0, state().lists.get(0).id);
        model.setQuery("Егор"); model.selectList(0);
        assertEquals(0, state().selectedListId); assertEquals(Collections.singletonList(0L), repository.folderIds);
        assertTrue(state().loading); assertTrue(state().items.isEmpty());
        repository.folders.get(0).success(Collections.singletonList(friend(2, "Ёгор", true)));
        assertEquals(2, state().visibleItems.get(0).id);
        model.selectList(FriendsViewModel.ALL_LISTS);
        assertEquals(1, state().items.get(0).id); assertEquals("Егор", state().query);
        model.selectList(-2); assertEquals(FriendsViewModel.ALL_LISTS, state().selectedListId);
    }

    @Test public void selectedFolderIntersectsSearchAndOnlineWithoutReplacingAllFriends() {
        model.ensureLoaded();
        repository.all.get(0).success(Arrays.asList(friend(1, "Егор", true), friend(2, "Мария", false)));
        model.setQuery("егор"); model.setOnlineOnly(true);
        model.selectList(7);
        assertTrue(state().loading); assertTrue(state().items.isEmpty());
        repository.folders.get(0).success(Arrays.asList(friend(1, "Ёгор", true), friend(3, "Егор", false)));
        assertEquals(7, state().selectedListId);
        assertEquals(1, state().visibleItems.size()); assertEquals(1, state().visibleItems.get(0).id);
        assertEquals("егор", state().query); assertTrue(state().onlineOnly);
        model.selectList(FriendsViewModel.ALL_LISTS);
        assertEquals(FriendsViewModel.ALL_LISTS, state().selectedListId); assertEquals(2, state().items.size());
        assertEquals(1, state().visibleItems.size()); assertEquals(1, repository.all.size());
    }

    @Test public void switchingFoldersCancelsAndRejectsLateResponsesEvenWhenReturningToSameId() {
        model.selectList(7); Pending<List<Friend>> first = repository.folders.get(0);
        model.selectList(8); Pending<List<Friend>> second = repository.folders.get(1);
        model.selectList(7); Pending<List<Friend>> third = repository.folders.get(2);
        assertTrue(first.canceled); assertTrue(second.canceled);
        first.success(Collections.singletonList(friend(91, "Old", false)));
        second.success(Collections.singletonList(friend(92, "Old", false)));
        assertTrue(state().loading); assertTrue(state().items.isEmpty());
        third.success(Collections.singletonList(friend(3, "Current", false)));
        assertEquals(3, state().items.get(0).id);
        first.error(new FriendsError(FriendsError.Kind.ACCESS));
        assertNull(state().error); assertEquals(3, state().items.get(0).id);
    }

    @Test public void choosingFolderCancelsFullLoadAndReturningStartsFreshLoad() {
        model.ensureLoaded(); Pending<List<Friend>> oldAll = repository.all.get(0);
        model.selectList(7); assertTrue(oldAll.canceled);
        oldAll.success(Collections.singletonList(friend(90, "Stale", false)));
        repository.folders.get(0).success(Collections.singletonList(friend(7, "Folder", true)));
        assertEquals(7, state().items.get(0).id);
        model.selectList(FriendsViewModel.ALL_LISTS); assertEquals(2, repository.all.size());
        assertTrue(state().loading); assertTrue(state().items.isEmpty());
        repository.all.get(1).success(Collections.singletonList(friend(1, "Fresh", false)));
        assertEquals(1, state().items.get(0).id);
    }

    @Test public void selectingFolderDuringFullLoadPublicationDoesNotStartStaleRequest() {
        androidx.lifecycle.Observer<FriendsViewModel.State> observer = state -> {
            if (state.loading && state.selectedListId == FriendsViewModel.ALL_LISTS) model.selectList(7);
        };
        model.state().observeForever(observer);
        try {
            model.ensureLoaded();
            assertTrue(repository.all.isEmpty());
            assertEquals(1, repository.folders.size());
            assertEquals(7, state().selectedListId);
        } finally { model.state().removeObserver(observer); }
    }

    @Test public void selectingAnotherFolderDuringPublicationDoesNotStartStaleFolderRequest() {
        androidx.lifecycle.Observer<FriendsViewModel.State> observer = state -> {
            if (state.loading && state.selectedListId == 7) model.selectList(8);
        };
        model.state().observeForever(observer);
        try {
            model.selectList(7);
            assertEquals(Collections.singletonList(8L), repository.folderIds);
            assertEquals(8, state().selectedListId);
        } finally { model.state().removeObserver(observer); }
    }

    @Test public void folderFailureDoesNotShowAllFriendsOrOverwriteThem() {
        model.ensureLoaded(); repository.all.get(0).success(Collections.singletonList(friend(1, "All", false)));
        model.setQuery("Егор"); model.setOnlineOnly(true);
        model.selectList(7); repository.folders.get(0).error(new FriendsError(FriendsError.Kind.ACCESS));
        assertEquals(FriendsError.Kind.ACCESS, state().error.kind); assertFalse(state().loaded);
        assertTrue(state().items.isEmpty()); assertEquals(7, state().selectedListId);
        assertEquals("Егор", state().query); assertTrue(state().onlineOnly);
        model.retry(); repository.folders.get(1).success(Collections.singletonList(friend(2, "Ёгор", true)));
        assertEquals(1, state().visibleItems.size()); assertEquals(2, state().visibleItems.get(0).id);
        repository.folders.get(0).error(new FriendsError(FriendsError.Kind.NETWORK));
        assertNull(state().error); assertEquals("Егор", state().query); assertTrue(state().onlineOnly);
        model.selectList(FriendsViewModel.ALL_LISTS); assertEquals(1, state().items.get(0).id); assertEquals(1, repository.all.size());
        assertEquals("Егор", state().query); assertTrue(state().onlineOnly); assertTrue(state().visibleItems.isEmpty());
    }

    @Test public void listCatalogErrorsAreSeparateAndRequireExplicitRetry() {
        model.ensureLoaded(); repository.all.get(0).success(Collections.singletonList(friend(1, "All", false)));
        model.ensureListsLoaded(); model.ensureListsLoaded(); assertEquals(1, repository.catalogs.size());
        repository.catalogs.get(0).error(new FriendsError(FriendsError.Kind.ACCESS));
        assertEquals(FriendsError.Kind.ACCESS, state().listsError.kind); assertNull(state().error);
        assertEquals(1, state().items.size()); model.ensureListsLoaded(); assertEquals(1, repository.catalogs.size());
        model.retryLists(); repository.catalogs.get(1).success(Arrays.asList(new FriendList(1, "Семья"), new FriendList(1, "Дубль"), new FriendList(2, "Друзья")));
        assertEquals(2, state().lists.size()); assertTrue(state().listsLoaded); assertNull(state().listsError);
        try { state().lists.clear(); fail("List catalog must be immutable"); } catch (UnsupportedOperationException expected) { }
    }

    @Test public void closingSelectorCancelsInitialCatalogAndReopeningStartsFreshRead() {
        model.ensureListsLoaded();
        Pending<List<FriendList>> old = repository.catalogs.get(0);
        model.cancelLists();
        assertTrue(old.canceled);
        assertFalse(state().listsLoading); assertFalse(state().listsLoaded); assertNull(state().listsError);
        old.success(Collections.singletonList(new FriendList(1, "Старый")));
        old.error(new FriendsError(FriendsError.Kind.ACCESS));
        assertTrue(state().lists.isEmpty()); assertNull(state().listsError);
        model.ensureListsLoaded();
        assertEquals(2, repository.catalogs.size()); assertTrue(state().listsLoading);
        repository.catalogs.get(1).success(Collections.singletonList(new FriendList(2, "Новый")));
        assertEquals(2, state().lists.get(0).id); assertTrue(state().listsLoaded);
    }

    @Test public void cancelingRefreshRetainsCompletedCatalogWithoutImplicitRefetch() {
        model.ensureListsLoaded();
        repository.catalogs.get(0).success(Collections.singletonList(new FriendList(1, "Семья")));
        model.refreshLists();
        Pending<List<FriendList>> refresh = repository.catalogs.get(1);
        model.cancelLists();
        assertTrue(refresh.canceled); assertTrue(state().listsLoaded); assertFalse(state().listsLoading);
        assertEquals(1, state().lists.get(0).id); assertNull(state().listsError);
        refresh.success(Collections.singletonList(new FriendList(2, "Поздний")));
        model.ensureListsLoaded();
        assertEquals(2, repository.catalogs.size()); assertEquals(1, state().lists.get(0).id);
    }

    @Test public void accountSwitchCancelsAndForgetsFolderAndListNames() {
        Context context = RuntimeEnvironment.getApplication();
        context.getSharedPreferences("session", Context.MODE_PRIVATE).edit().clear().commit();
        Session.save(context, "synthetic-token-a", "41");
        FriendsViewModel accountModel = new FriendsViewModel(context, repository, null);
        try {
            accountModel.ensureListsLoaded(); accountModel.selectList(7);
            accountModel.setQuery("Частный поиск"); accountModel.setOnlineOnly(true);
            Pending<List<FriendList>> oldLists = repository.catalogs.get(0);
            Pending<List<Friend>> oldFolder = repository.folders.get(0);
            Session.save(context, "synthetic-token-b", "42"); accountModel.sessionChanged();
            assertTrue(oldLists.canceled); assertTrue(oldFolder.canceled);
            oldLists.success(Collections.singletonList(new FriendList(7, "Old")));
            oldFolder.success(Collections.singletonList(friend(91, "Old", false)));
            assertEquals(FriendsViewModel.ALL_LISTS, accountModel.getCurrentState().selectedListId);
            assertEquals("", accountModel.getCurrentState().query);
            assertFalse(accountModel.getCurrentState().onlineOnly);
            assertTrue(accountModel.getCurrentState().lists.isEmpty()); assertTrue(accountModel.getCurrentState().items.isEmpty());
        } finally {
            accountModel.onCleared();
            context.getSharedPreferences("session", Context.MODE_PRIVATE).edit().clear().commit();
        }
    }

    @Test public void offlineFullDirectoryIsNeverPresentedOrWrittenAsFolderMembership() {
        Context context = RuntimeEnvironment.getApplication();
        context.getSharedPreferences("session", Context.MODE_PRIVATE).edit().clear().commit();
        Session.save(context, "synthetic-token-a", "41");
        FakeStore store = new FakeStore();
        FriendsViewModel accountModel = new FriendsViewModel(context, repository, store);
        try {
            accountModel.ensureLoaded();
            store.read.loaded(new FriendsSnapshotStore.Snapshot(Collections.singletonList(friend(1, "Cached", true)), 100));
            assertTrue(accountModel.getCurrentState().fromCache);
            accountModel.selectList(7);
            assertTrue(accountModel.getCurrentState().items.isEmpty());
            assertFalse(accountModel.getCurrentState().fromCache);
            repository.folders.get(0).success(Collections.singletonList(friend(2, "Folder", true)));
            assertEquals(2, accountModel.getCurrentState().items.get(0).id);
            assertEquals(0, store.writes);
            accountModel.selectList(FriendsViewModel.ALL_LISTS);
            assertTrue(accountModel.getCurrentState().fromCache);
            assertEquals(1, accountModel.getCurrentState().items.get(0).id);
        } finally {
            accountModel.onCleared();
            context.getSharedPreferences("session", Context.MODE_PRIVATE).edit().clear().commit();
        }
    }

    @Test public void folderAuthFailureClearsAllSnapshotsInvalidatesDiskAndCancelsCatalog() {
        Context context = RuntimeEnvironment.getApplication();
        context.getSharedPreferences("session", Context.MODE_PRIVATE).edit().clear().commit();
        Session.save(context, "synthetic-token-a", "41");
        FakeStore store = new FakeStore();
        FriendsViewModel accountModel = new FriendsViewModel(context, repository, store);
        try {
            accountModel.ensureLoaded();
            repository.all.get(0).success(Collections.singletonList(friend(1, "All", false)));
            accountModel.ensureListsLoaded();
            Pending<List<FriendList>> catalog = repository.catalogs.get(0);
            accountModel.selectList(7);
            Pending<List<Friend>> folder = repository.folders.get(0);
            folder.error(new FriendsError(FriendsError.Kind.AUTH));
            assertTrue(catalog.canceled); assertTrue(folder.canceled);
            assertEquals(1, store.invalidations);
            assertEquals(FriendsError.Kind.AUTH, accountModel.getCurrentState().error.kind);
            assertEquals(FriendsError.Kind.AUTH, accountModel.getCurrentState().listsError.kind);
            assertTrue(accountModel.getCurrentState().items.isEmpty());
            catalog.success(Collections.singletonList(new FriendList(7, "Stale")));
            folder.success(Collections.singletonList(friend(8, "Stale", false)));
            assertTrue(accountModel.getCurrentState().lists.isEmpty());
            assertTrue(accountModel.getCurrentState().items.isEmpty());
            accountModel.selectList(FriendsViewModel.ALL_LISTS);
            assertEquals(FriendsError.Kind.AUTH, accountModel.getCurrentState().error.kind);
            assertTrue(accountModel.getCurrentState().items.isEmpty());
            assertEquals(1, repository.all.size());
            assertEquals("synthetic-token-a", Session.getToken(context));
        } finally {
            accountModel.onCleared();
            context.getSharedPreferences("session", Context.MODE_PRIVATE).edit().clear().commit();
        }
    }

    @Test public void catalogAuthFailureCancelsFolderAndRejectsLateMembership() {
        model.ensureLoaded();
        repository.all.get(0).success(Collections.singletonList(friend(1, "All", false)));
        model.ensureListsLoaded();
        Pending<List<FriendList>> catalog = repository.catalogs.get(0);
        model.selectList(7);
        Pending<List<Friend>> folder = repository.folders.get(0);
        catalog.error(new FriendsError(FriendsError.Kind.AUTH));
        assertTrue(catalog.canceled); assertTrue(folder.canceled);
        assertEquals(FriendsError.Kind.AUTH, state().listsError.kind);
        assertEquals(FriendsError.Kind.AUTH, state().error.kind);
        assertFalse(state().listsLoading || state().loading || state().loaded);
        folder.success(Collections.singletonList(friend(8, "Stale", false)));
        assertTrue(state().items.isEmpty());
        model.ensureLoaded(); model.ensureListsLoaded();
        assertEquals(1, repository.folders.size()); assertEquals(1, repository.catalogs.size());
    }

    @Test public void clearedModelCancelsBothOperationsAndSuppressesCallbacks() {
        model.ensureListsLoaded(); model.selectList(8);
        Pending<List<FriendList>> catalog = repository.catalogs.get(0);
        Pending<List<Friend>> folder = repository.folders.get(0);
        model.onCleared(); assertTrue(catalog.canceled); assertTrue(folder.canceled); assertTrue(repository.closed);
        catalog.success(Collections.singletonList(new FriendList(8, "Old")));
        folder.success(Collections.singletonList(friend(91, "Old", false)));
        assertTrue(state().lists.isEmpty()); assertTrue(state().items.isEmpty());
    }

    private static Friend friend(long id, String name, boolean online) {
        return new Friend(id, name, "Тест", "", online, false, 0, 0, "");
    }
    private static final class Pending<T> implements FriendsRepository.Request {
        final FriendsRepository.Callback<T> callback;
        boolean canceled;
        Pending(FriendsRepository.Callback<T> callback) { this.callback = callback; }
        void success(T value) { callback.success(value); }
        void error(FriendsError value) { callback.error(value); }
        @Override public void cancel() { canceled = true; }
    }
    private static final class FakeRepository implements FriendsRepository {
        final List<Pending<List<Friend>>> all = new ArrayList<>(), folders = new ArrayList<>();
        final List<Long> folderIds = new ArrayList<>();
        final List<Pending<List<FriendList>>> catalogs = new ArrayList<>();
        boolean closed;
        @Override public Request load(Callback<List<Friend>> callback) {
            Pending<List<Friend>> request = new Pending<>(callback); all.add(request); return request;
        }
        @Override public Request loadList(long id, Callback<List<Friend>> callback) {
            Pending<List<Friend>> request = new Pending<>(callback); folderIds.add(id); folders.add(request); return request;
        }
        @Override public Request loadLists(Callback<List<FriendList>> callback) {
            Pending<List<FriendList>> request = new Pending<>(callback); catalogs.add(request); return request;
        }
        @Override public void close() { closed = true; }
    }
    private static final class FakeStore implements FriendsSnapshotStore {
        Callback read;
        int writes, invalidations;
        @Override public void read(String account, long generation, Callback callback) { read = callback; }
        @Override public void write(String account, long generation, List<Friend> friends) { writes++; }
        @Override public void invalidate(String account, long generation) { invalidations++; }
        @Override public void close() { }
    }
}
