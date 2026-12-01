package com.vktea.groups;

import static org.junit.Assert.*;
import android.content.Context;
import com.vktea.auth.Session;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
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
public class GroupsCacheViewModelTest {
    private Context context;
    private FakeRepository repo;
    private FakeSnapshots disk;
    private GroupsViewModel model;
    @Before public void setup() {
        context = RuntimeEnvironment.getApplication();
        Session.save(context, "synthetic-token", "101");
        repo = new FakeRepository(); disk = new FakeSnapshots();
        model = new GroupsViewModel(context, repo, disk);
    }
    private Group group(long id, boolean role) { return new Group(id, "Synthetic", "url", "", "activity", "group", 0, role, 0, 100, true); }
    @Test public void cacheAppearsOnFailureAndCannotOverrideNewerLiveRows() {
        model.ensureLoaded();
        repo.callbacks.get(0).error(new GroupsError(GroupsError.Kind.NETWORK));
        disk.callback.loaded(new GroupsSnapshotStore.Snapshot(Collections.singletonList(group(1, false)), System.currentTimeMillis()));
        assertTrue(model.getCurrentState().fromCache); assertEquals(1, model.getCurrentState().items.get(0).id);
        model.setManagementOnly(true); assertFalse(model.getCurrentState().managementOnly);
        model.retry(); repo.callbacks.get(1).success(Collections.singletonList(group(2, true)));
        assertFalse(model.getCurrentState().fromCache); assertEquals(2, model.getCurrentState().items.get(0).id);
        disk.callback.loaded(new GroupsSnapshotStore.Snapshot(Collections.singletonList(group(1, false)), System.currentTimeMillis()));
        assertEquals(2, model.getCurrentState().items.get(0).id);
    }
    @Test public void permissionFailureDiscardsAndInvalidatesCache() {
        model.ensureLoaded();
        disk.callback.loaded(new GroupsSnapshotStore.Snapshot(Collections.singletonList(group(1, false)), System.currentTimeMillis()));
        repo.callbacks.get(0).error(new GroupsError(GroupsError.Kind.ACCESS));
        assertTrue(model.getCurrentState().items.isEmpty()); assertTrue(disk.invalidated);
    }
    @Test public void sessionSwitchClearsAndRejectsLateCacheAndNetwork() {
        model.ensureLoaded();
        GroupsSnapshotStore.Callback staleCache = disk.callback;
        GroupsRepository.Callback<List<Group>> staleNetwork = repo.callbacks.get(0);
        Session.save(context, "second-synthetic-token", "202"); model.sessionChanged();
        staleCache.loaded(new GroupsSnapshotStore.Snapshot(Collections.singletonList(group(1, false)), System.currentTimeMillis()));
        staleNetwork.success(Collections.singletonList(group(2, true)));
        assertTrue(model.getCurrentState().items.isEmpty()); assertFalse(model.getCurrentState().loaded);
        assertTrue(repo.cancelled);
    }
    private static class FakeSnapshots implements GroupsSnapshotStore {
        Callback callback; boolean invalidated;
        @Override public void read(String account, long generation, Callback callback) { this.callback = callback; }
        @Override public void write(String account, long generation, List<Group> groups) { }
        @Override public void invalidate(String account, long generation) { invalidated = true; }
        @Override public void close() { }
    }
    private static class FakeRepository implements GroupsRepository {
        final List<Callback<List<Group>>> callbacks = new ArrayList<>(); boolean cancelled;
        @Override public Request load(Callback<List<Group>> callback) { callbacks.add(callback); return () -> cancelled = true; }
        @Override public void close() { }
    }
}
