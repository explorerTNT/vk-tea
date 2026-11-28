package com.vktea.friends;

import static org.junit.Assert.*;
import android.content.Context;
import com.vktea.auth.Session;
import java.util.ArrayList;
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

@RunWith(RobolectricTestRunner.class)
@Config(sdk = 28)
@LooperMode(LooperMode.Mode.PAUSED)
public class FriendsCachedViewModelTest {
    private Context context;
    private FakeRepository repository;
    private FakeStore store;
    private FriendsViewModel model;
    @Before public void setup() {
        context = RuntimeEnvironment.getApplication();
        context.getSharedPreferences("session", Context.MODE_PRIVATE).edit().clear().commit();
        Session.save(context, "synthetic-token", "101");
        repository = new FakeRepository(); store = new FakeStore();
        model = new FriendsViewModel(context, repository, store);
    }
    @After public void cleanup() {
        model.onCleared();
        context.getSharedPreferences("session", Context.MODE_PRIVATE).edit().clear().commit();
    }
    private static Friend friend(long id, boolean online) {
        return new Friend(id, "Synthetic", "User", "", online, false, 0, 0, "");
    }
    @Test public void cacheShownDuringOfflineFailureWithoutClaimingOnlineStatus() {
        model.ensureLoaded();
        store.reads.get(0).loaded(new FriendsSnapshotStore.Snapshot(Collections.singletonList(friend(42, true)), 100));
        assertTrue(model.getCurrentState().fromCache);
        assertEquals(100, model.getCurrentState().cacheTime);
        assertEquals(0, model.getCurrentState().onlineCount);
        model.setOnlineOnly(true);
        assertFalse(model.getCurrentState().onlineOnly);
        repository.callbacks.get(0).error(new FriendsError(FriendsError.Kind.NETWORK));
        assertTrue(model.getCurrentState().fromCache);
        assertEquals(42, model.getCurrentState().items.get(0).id);
    }
    @Test public void lateCacheCannotOverrideFreshCompleteNetworkSnapshot() {
        model.ensureLoaded();
        repository.callbacks.get(0).success(Collections.singletonList(friend(43, true)));
        store.reads.get(0).loaded(new FriendsSnapshotStore.Snapshot(Collections.singletonList(friend(42, false)), 100));
        assertFalse(model.getCurrentState().fromCache);
        assertEquals(43, model.getCurrentState().items.get(0).id);
        assertEquals(1, store.writes.size()); assertEquals(43, store.writes.get(0).get(0).id);
    }
    @Test public void lateCacheAfterOfflineErrorCanStillBeShownButAccessDenialClearsIt() {
        model.ensureLoaded();
        repository.callbacks.get(0).error(new FriendsError(FriendsError.Kind.NETWORK));
        store.reads.get(0).loaded(new FriendsSnapshotStore.Snapshot(Collections.singletonList(friend(42, false)), 100));
        assertTrue(model.getCurrentState().fromCache);
        model.refresh();
        repository.callbacks.get(1).error(new FriendsError(FriendsError.Kind.ACCESS));
        assertFalse(model.getCurrentState().fromCache); assertTrue(model.getCurrentState().items.isEmpty());
        assertEquals(1, store.invalidations);
    }
    @Test public void accountSwitchCancelsAndIgnoresBothOldNetworkAndDisk() {
        model.ensureLoaded();
        Session.save(context, "other-synthetic-token", "202");
        model.sessionChanged();
        assertTrue(repository.requests.get(0).cancelled);
        repository.callbacks.get(0).success(Collections.singletonList(friend(42, false)));
        store.reads.get(0).loaded(new FriendsSnapshotStore.Snapshot(Collections.singletonList(friend(42, false)), 100));
        assertTrue(model.getCurrentState().items.isEmpty());
        assertTrue(store.writes.isEmpty());
        model.ensureLoaded();
        repository.callbacks.get(1).success(Collections.singletonList(friend(43, false)));
        assertEquals(43, model.getCurrentState().items.get(0).id);
        assertEquals("202", store.writeAccounts.get(0));
    }
    @Test public void deniedSessionNeverRendersLateSnapshot() {
        model.ensureLoaded();
        repository.callbacks.get(0).error(new FriendsError(FriendsError.Kind.AUTH));
        store.reads.get(0).loaded(new FriendsSnapshotStore.Snapshot(Collections.singletonList(friend(42, false)), 100));
        assertTrue(model.getCurrentState().items.isEmpty()); assertFalse(model.getCurrentState().fromCache);
        assertEquals(1, store.invalidations);
    }
    @Test public void missingOrExpiredSnapshotDoesNotBlockOnlineData() {
        model.ensureLoaded();
        store.reads.get(0).loaded(null);
        repository.callbacks.get(0).success(Collections.singletonList(friend(7, true)));
        assertFalse(model.getCurrentState().fromCache);
        assertEquals(7, model.getCurrentState().items.get(0).id);
        assertEquals(1, model.getCurrentState().onlineCount);
    }
    private static final class FakeRepository implements FriendsRepository {
        final List<Callback<List<Friend>>> callbacks = new ArrayList<>();
        final List<FakeRequest> requests = new ArrayList<>();
        @Override public Request load(Callback<List<Friend>> callback) {
            callbacks.add(callback); FakeRequest request = new FakeRequest(); requests.add(request); return request;
        }
        @Override public void close() { }
    }
    private static final class FakeRequest implements FriendsRepository.Request {
        boolean cancelled;
        @Override public void cancel() { cancelled = true; }
    }
    private static final class FakeStore implements FriendsSnapshotStore {
        final List<Callback> reads = new ArrayList<>();
        final List<List<Friend>> writes = new ArrayList<>();
        final List<String> writeAccounts = new ArrayList<>();
        int invalidations;
        @Override public void read(String account, long session, Callback callback) { reads.add(callback); }
        @Override public void write(String account, long session, List<Friend> friends) { writeAccounts.add(account); writes.add(friends); }
        @Override public void invalidate(String account, long session) { invalidations++; }
        @Override public void close() { }
    }
}
