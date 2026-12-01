package com.vktea.audio;

import android.content.Context;
import android.os.Handler;
import android.os.Looper;

import androidx.annotation.Nullable;
import androidx.media3.common.MediaItem;
import androidx.media3.common.util.UnstableApi;

import com.vktea.R;
import com.vktea.auth.Session;

import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;

/** One explicit, process-local batch. All public methods and notifications use the main thread. */
@UnstableApi
public final class AudioBatchQueue {
    public static final int MAX_ITEMS = 1000;
    // The final size is unknown before resolution; the cache also checks space during writes.
    static final long MIN_FREE_BYTES = 16L * 1024 * 1024;

    public enum Status { IDLE, RUNNING, CANCELLING, COMPLETED, CANCELLED, FAILED, SESSION_CHANGED }
    public interface Listener { void onChanged(Snapshot snapshot); }
    public static final class Snapshot {
        public final Status status;
        public final int total, processed, saved, skipped, failed;
        public final String currentTitle, message;
        private Snapshot(AudioBatchQueue queue) {
            status = queue.status; total = queue.total; processed = queue.processed;
            saved = queue.saved; skipped = queue.skipped; failed = queue.failed;
            currentTitle = queue.currentTitle; message = queue.message;
        }
    }

    interface Request { void cancel(); }
    enum StartStatus { STARTED, ALREADY_SAVED, BUSY, INVALID }
    static final class StartResult {
        final StartStatus status;
        final Request request;
        StartResult(StartStatus status, @Nullable Request request) { this.status = status; this.request = request; }
    }
    interface Completion { void complete(boolean success, String message); }
    interface Backend {
        long session();
        boolean authorized();
        long freeBytes();
        boolean isSaved(String id);
        StartResult start(MediaItem item, long expectedSession, Completion callback);
        String text(int resource);
    }

    private static AudioBatchQueue instance;
    public static AudioBatchQueue get(Context context) {
        requireMain();
        if (instance == null) {
            Context app = context.getApplicationContext();
            instance = new AudioBatchQueue(new Backend() {
                @Override public long session() { return Session.generation(); }
                @Override public boolean authorized() { return Session.isAuthorized(app); }
                @Override public long freeBytes() { return app.getNoBackupFilesDir().getUsableSpace(); }
                @Override public boolean isSaved(String id) { return AudioOfflineCache.isSaved(app, id); }
                @Override public StartResult start(MediaItem item, long expectedSession, Completion callback) {
                    synchronized (Session.class) {
                        if (Session.generation() != expectedSession || !Session.isAuthorized(app))
                            return new StartResult(StartStatus.INVALID, null);
                        AudioOfflineCache.BatchStart result = AudioOfflineCache.startForBatch(app, item, expectedSession, callback::complete);
                        Request handle = result.request == null ? null : result.request::cancel;
                        return new StartResult(StartStatus.valueOf(result.status.name()), handle);
                    }
                }
                @Override public String text(int resource) { return app.getString(resource); }
            }, new Handler(Looper.getMainLooper()));
            Session.addChangeListener(instance::sessionChanged);
        }
        return instance;
    }

    private final Backend backend;
    private final Handler main;
    private final ArrayList<Listener> listeners = new ArrayList<>();
    private List<MediaItem> items = Collections.emptyList();
    private Status status = Status.IDLE;
    private int total, processed, saved, skipped, failed, index;
    private long session, run, attempt, revision;
    private String currentTitle = "", message = "";
    private Request request;

    AudioBatchQueue(Backend backend, Handler main) { this.backend = backend; this.main = main; }

    public Snapshot snapshot() { requireMain(); return new Snapshot(this); }
    public void addListener(Listener listener) { requireMain(); if (listener != null && !listeners.contains(listener)) listeners.add(listener); }
    public void removeListener(Listener listener) { requireMain(); listeners.remove(listener); }

    /** Returns false for a busy queue, empty/oversized input, or stale/unauthorized session. */
    public boolean start(List<MediaItem> input, long expectedSessionGeneration) {
        requireMain();
        if (status == Status.RUNNING || status == Status.CANCELLING || input == null || input.isEmpty()
                || input.size() > MAX_ITEMS || !backend.authorized() || backend.session() != expectedSessionGeneration) return false;
        LinkedHashMap<String, MediaItem> distinct = new LinkedHashMap<>();
        for (MediaItem item : input) if (item != null && !distinct.containsKey(item.mediaId)) distinct.put(item.mediaId, item);
        if (distinct.isEmpty()) return false;
        items = new ArrayList<>(distinct.values());
        total = items.size(); processed = saved = skipped = failed = index = 0;
        session = expectedSessionGeneration; currentTitle = message = ""; request = null;
        status = Status.RUNNING; long currentRun = ++run;
        publish();
        main.post(() -> advance(currentRun));
        return true;
    }

    public void cancel() {
        requireMain();
        if (status != Status.RUNNING) return;
        if (request == null) { finish(Status.CANCELLED, ""); return; }
        status = Status.CANCELLING;
        Request owned = request;
        publish();
        owned.cancel();
    }

    void sessionChanged() {
        requireMain();
        if (status != Status.RUNNING && status != Status.CANCELLING) {
            if (session != backend.session()) {
                total = processed = saved = skipped = failed = index = 0;
                session = backend.session();
                finish(Status.IDLE, "");
            }
            return;
        }
        if (currentSession()) return;
        Request owned = request;
        // A newly authorized account must not see the previous account's progress.
        total = processed = saved = skipped = failed = index = 0;
        session = backend.session();
        finish(Status.SESSION_CHANGED, backend.text(R.string.audio_batch_session_changed));
        if (owned != null) owned.cancel();
    }

    private boolean currentSession() { return backend.authorized() && session == backend.session(); }
    private void advance(long currentRun) {
        if (currentRun != run || status != Status.RUNNING) return;
        if (!currentSession()) { sessionChanged(); return; }
        if (index >= items.size()) { finish(Status.COMPLETED, ""); return; }
        MediaItem item = items.get(index);
        currentTitle = item.mediaMetadata.title == null ? "" : item.mediaMetadata.title.toString();
        if (currentTitle.length() > 160) currentTitle = currentTitle.substring(0, 160);
        if (!VkAudioIds.isVk(item) || Boolean.FALSE.equals(item.mediaMetadata.isPlayable)) {
            skipped++; processed++; index++; publish(); main.post(() -> advance(currentRun)); return;
        }
        try {
            boolean alreadySaved = backend.isSaved(item.mediaId);
            if (!currentSession()) { sessionChanged(); return; }
            if (alreadySaved) {
                skipped++; processed++; index++; publish(); main.post(() -> advance(currentRun)); return;
            }
            if (backend.freeBytes() < MIN_FREE_BYTES) {
                failed++; finish(Status.FAILED, backend.text(R.string.audio_batch_insufficient_space)); return;
            }
            final long currentAttempt = ++attempt;
            StartResult result = backend.start(item, session, (ok, text) -> main.post(() -> completed(currentRun, currentAttempt, ok, text)));
            if (result != null && result.status == StartStatus.STARTED) request = result.request;
            if (!currentSession()) { sessionChanged(); return; }
            if (result == null || result.status == null) { failed++; finish(Status.FAILED, backend.text(R.string.audio_batch_start_failed)); return; }
            switch (result.status) {
                case ALREADY_SAVED:
                    skipped++; processed++; index++; publish(); main.post(() -> advance(currentRun)); return;
                case BUSY:
                    finish(Status.FAILED, backend.text(R.string.audio_batch_storage_busy)); return;
                case INVALID:
                    failed++; finish(Status.FAILED, backend.text(R.string.audio_batch_start_failed)); return;
                case STARTED:
                    if (result.request == null) { failed++; finish(Status.FAILED, backend.text(R.string.audio_batch_start_failed)); return; }
                    request = result.request; publish(); return;
            }
        } catch (RuntimeException ignored) {
            // Provider details can contain private URLs or paths; expose only a fixed message.
            failed++; finish(Status.FAILED, backend.text(R.string.audio_batch_start_failed));
        }
    }

    private void completed(long currentRun, long currentAttempt, boolean ok, String detail) {
        if (run != currentRun || attempt != currentAttempt || (status != Status.RUNNING && status != Status.CANCELLING)) return;
        request = null;
        if (!currentSession()) { sessionChanged(); return; }
        if (status == Status.CANCELLING) { finish(Status.CANCELLED, ""); return; }
        processed++; index++;
        if (!ok) { failed++; finish(Status.FAILED, detail == null ? "" : detail); return; }
        saved++; publish(); main.post(() -> advance(currentRun));
    }

    private void finish(Status result, String detail) {
        run++; status = result; message = detail; currentTitle = ""; request = null;
        items = Collections.emptyList(); publish();
    }
    private void publish() {
        Snapshot state = new Snapshot(this);
        long publishedRevision = ++revision;
        for (Listener listener : new ArrayList<>(listeners)) {
            if (publishedRevision != revision) break;
            try { listener.onChanged(state); }
            catch (RuntimeException ignored) { /* An observer must not stall saving. */ }
        }
    }
    private static void requireMain() {
        if (Looper.myLooper() != Looper.getMainLooper()) throw new IllegalStateException("Main thread required");
    }
}
