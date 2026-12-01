package com.vktea.msg;

import android.content.Context;
import android.os.Handler;
import android.os.Looper;
import com.vktea.auth.Session;
import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/** Disk and Keystore work stay off the UI thread. Results are session checked again by the caller. */
final class AsyncDialogsSnapshotStore implements DialogsSnapshotStore {
    private final Context context;
    private final DialogsDiskCache disk;
    private final ExecutorService worker = Executors.newSingleThreadExecutor();
    private final Handler main = new Handler(Looper.getMainLooper());
    private volatile boolean closed;
    private DialogsDiskCache.WriteTicket ticket;
    AsyncDialogsSnapshotStore(Context context) {
        this.context = context.getApplicationContext();
        disk = new DialogsDiskCache(this.context);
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
    @Override public void write(String account, long sessionGeneration, List<Dialog> dialogs, long savedAt) {
        if (closed) return;
        DialogsDiskCache.WriteTicket reserved = ticket;
        ticket = null;
        if (reserved == null) return;
        java.util.ArrayList<Dialog> safe = new java.util.ArrayList<>();
        for (Dialog dialog : dialogs) {
            if (dialog == null) return;
            safe.add(new Dialog(dialog.peerId, dialog.title, "", "", 0, false, 0));
        }
        worker.execute(() -> { if (!closed) disk.write(account, sessionGeneration, safe, savedAt, reserved); });
    }
    @Override public void invalidate(String account, long sessionGeneration) {
        synchronized (Session.class) {
            Session.Snapshot current = Session.snapshot(context);
            if (!closed && current.generation == sessionGeneration && account != null
                    && account.equals(current.userId)) DialogsDiskCache.clear(context);
        }
    }
    @Override public void close() { closed = true; worker.shutdownNow(); }
}
