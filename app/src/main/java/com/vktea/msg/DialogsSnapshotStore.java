package com.vktea.msg;

import java.util.List;

/** Private, best-effort snapshot store. Callbacks are delivered on the UI thread. */
interface DialogsSnapshotStore extends AutoCloseable {
    final class Snapshot {
        final List<Dialog> dialogs;
        final long savedAt;
        Snapshot(List<Dialog> dialogs, long savedAt) { this.dialogs = dialogs; this.savedAt = savedAt; }
    }
    interface Callback { void loaded(Snapshot result); }
    default void beginNetworkLoad(String account, long sessionGeneration) { }
    void read(String account, long sessionGeneration, Callback callback);
    void write(String account, long sessionGeneration, List<Dialog> dialogs, long savedAt);
    void invalidate(String account, long sessionGeneration);
    @Override void close();
}
