package com.vktea.feed;

import android.content.Context;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;
import android.view.View;
import android.widget.PopupMenu;
import android.widget.Toast;

import com.vktea.R;
import com.vktea.auth.Session;
import com.vktea.pin.PinGuard;

import java.io.IOException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/** Queues bounded batches without retaining an Activity or logging private sources. */
final class PostPhotoBatchUi {
    private static final Handler MAIN = new Handler(Looper.getMainLooper());
    private static final PostPhotoQueue QUEUE = new PostPhotoQueue(8);
    private static final ExecutorService WORKERS = Executors.newFixedThreadPool(2, r -> {
        Thread thread = new Thread(r, "vk-tea-photo-save"); thread.setDaemon(true); return thread;
    });
    private PostPhotoBatchUi() { }

    static boolean hasPhotos(Post post) { return new PostPhotoResolver.Snapshot(post).eligible(); }

    static void showOnly(View anchor, Post post, long session) {
        if (!hasPhotos(post)) return;
        PopupMenu menu = new PopupMenu(anchor.getContext(), anchor);
        menu.getMenu().add(0, 1, 0, R.string.post_photos_save_all);
        menu.setOnMenuItemClickListener(item -> {
            if (item.getItemId() != 1) return false;
            start(anchor.getContext(), post, session);
            return true;
        });
        menu.show();
    }

    static void start(Context context, Post post, long session) {
        Context app = context.getApplicationContext();
        if (Session.generation() != session || !Session.isAuthorized(app) || PinGuard.isLocked(app)) return;
        if (Build.VERSION.SDK_INT < 29) { toast(app, R.string.post_photos_unsupported); return; }
        PostPhotoResolver.Snapshot snapshot = new PostPhotoResolver.Snapshot(post);
        if (!snapshot.eligible()) { toast(app, R.string.post_photos_no_photos); return; }
        final PhotoExports.Check captured;
        try { captured = PhotoExports.captureCheck(app); }
        catch (RuntimeException error) { toast(app, R.string.post_photos_failed_to_start); return; }
        PhotoExports.Check check = sessionCheck(app, session, captured);
        boolean queued = QUEUE.submit(() -> {
            PostPhotoResolver.Discovery discovered = new PostPhotoResolver.Discovery(snapshot.known, false);
            PostPhotoBatch.Result result;
            try {
                check.check();
                discovered = PostPhotoResolver.resolve(app, snapshot, check, PostPhotoResolver.VK);
                result = PostPhotoBatch.run(app, discovered.sources, check, PhotoExports::saveGallery, WORKERS);
            } catch (Exception cancelled) {
                result = new PostPhotoBatch.Result(discovered.sources.size(), 0, 0, true);
            }
            PostPhotoBatch.Result completed = result;
            boolean complete = discovered.complete;
            MAIN.post(() -> deliver(app, session, completed, complete));
        });
        toast(app, queued ? R.string.post_photos_queued : R.string.post_photos_queue_full);
    }

    static PhotoExports.Check sessionCheck(Context app, long session, PhotoExports.Check captured) {
        return () -> {
            if (Session.generation() != session || !Session.isAuthorized(app)) throw new IOException("Photo batch cancelled");
            captured.check();
        };
    }

    private static void deliver(Context app, long session, PostPhotoBatch.Result result, boolean complete) {
        if (Session.generation() != session || !Session.isAuthorized(app)) return;
        if (PinGuard.isLocked(app)) {
            new DeferredSummary(app, session, result, complete).register();
            return;
        }
        if (result.total == 0 && complete && !result.cancelled) { toast(app, R.string.post_photos_no_photos); return; }
        int message = result.cancelled ? R.string.post_photos_cancelled
                : !complete ? R.string.post_photos_incomplete : R.string.post_photos_result;
        Toast.makeText(app, app.getString(message, result.saved, result.total, result.failed), Toast.LENGTH_LONG).show();
    }

    private static void toast(Context context, int message) {
        Toast.makeText(context, message, Toast.LENGTH_SHORT).show();
    }

    /** Keep only counts while locked; never show an old account's result in a new session. */
    private static final class DeferredSummary implements Runnable {
        final Context app; final long session; final PostPhotoBatch.Result result; final boolean complete;
        final Runnable sessionChanged = this::cancel;
        DeferredSummary(Context app, long session, PostPhotoBatch.Result result, boolean complete) {
            this.app = app; this.session = session; this.result = result; this.complete = complete;
        }
        void register() {
            Session.addChangeListener(sessionChanged);
            PinGuard.addUnlockListener(this);
            if (Session.generation() != session) cancel();
            else if (!PinGuard.isLocked(app)) run();
        }
        void cancel() {
            Session.removeChangeListener(sessionChanged);
            PinGuard.removeUnlockListener(this);
        }
        @Override public void run() {
            cancel();
            if (Session.generation() == session && Session.isAuthorized(app) && !PinGuard.isLocked(app)) deliver(app, session, result, complete);
        }
    }
}
