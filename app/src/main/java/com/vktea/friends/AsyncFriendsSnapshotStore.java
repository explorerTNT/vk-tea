package com.vktea.friends;

import android.content.Context;
import android.os.Handler;
import android.os.Looper;
import com.vktea.auth.Session;
import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/** Disk and Keystore work stay off the UI thread. Results are session checked again by the caller. */
final class AsyncFriendsSnapshotStore implements FriendsSnapshotStore {
    private final Context context;
    private final FriendsDiskCache disk;
    private final ExecutorService worker = Executors.newSingleThreadExecutor();
    private final Handler main = new Handler(Looper.getMainLooper());
    private volatile boolean closed;
    private FriendsDiskCache.WriteTicket ticket;
    AsyncFriendsSnapshotStore(Context context) {
        this.context = context.getApplicationContext();
        disk = new FriendsDiskCache(this.context);
    }
    @Override public void beginNetworkLoad(String account, long sessionGeneration) {
        ticket = closed ? null : disk.reserveWrite(account, sessionGeneration);
    }
    @Override public void read(String account, long sessionGeneration, Callback callback) {
        if (closed) return;
        worker.execute(() -> {
            Snapshot result = disk.read(account, sessionGeneration, System.currentTimeMillis());
            main.post(() -> { if (!closed) callback.loaded(result); });
        });
    }
    @Override public void write(String account, long sessionGeneration, List<Friend> friends) {
        if (closed) return;
        long saved = System.currentTimeMillis();
        FriendsDiskCache.WriteTicket reserved = ticket;
        ticket = null;
        if (reserved == null) return;
        worker.execute(() -> { if (!closed) disk.write(account, sessionGeneration, friends, saved, reserved); });
    }
    @Override public void invalidate(String account, long sessionGeneration) {
        synchronized (Session.class) {
            Session.Snapshot current = Session.snapshot(context);
            if (!closed && current.generation == sessionGeneration && account != null
                    && account.equals(current.userId)) FriendsDiskCache.clear(context);
        }
    }
    @Override public void close() { closed = true; worker.shutdownNow(); }
}
