package com.vktea.friends;

import java.util.List;

/** Private, best-effort snapshot store. Callbacks are delivered on the UI thread. */
interface FriendsSnapshotStore extends AutoCloseable {
    final class Snapshot {
        final List<Friend> friends;
        final long savedAt;
        Snapshot(List<Friend> friends, long savedAt) { this.friends = friends; this.savedAt = savedAt; }
    }
    interface Callback { void loaded(Snapshot result); }
    default void beginNetworkLoad(String account, long sessionGeneration) { }
    void read(String account, long sessionGeneration, Callback callback);
    void write(String account, long sessionGeneration, List<Friend> friends);
    void invalidate(String account, long sessionGeneration);
    @Override void close();
}
