package com.vktea.groups;

import java.util.List;

/** Private, best-effort snapshot store. Callbacks are delivered on the UI thread. */
interface GroupsSnapshotStore extends AutoCloseable {
    final class Snapshot {
        final List<Group> groups;
        final long savedAt;
        Snapshot(List<Group> groups, long savedAt) { this.groups = groups; this.savedAt = savedAt; }
    }
    interface Callback { void loaded(Snapshot result); }
    default void beginNetworkLoad(String account, long sessionGeneration) { }
    void read(String account, long sessionGeneration, Callback callback);
    void write(String account, long sessionGeneration, List<Group> groups);
    void invalidate(String account, long sessionGeneration);
    @Override void close();
}
