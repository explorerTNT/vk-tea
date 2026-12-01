package com.vktea.audio;

import android.content.Context;
import android.os.Handler;
import android.os.Looper;

import androidx.annotation.Nullable;
import androidx.media3.common.MediaItem;
import androidx.media3.common.util.UnstableApi;

import com.vktea.R;
import com.vktea.auth.Session;
import com.vktea.audio.catalog.VkAudioRepository;
import com.vktea.audio.catalog.VkAudioPage;
import com.vktea.audio.catalog.VkAudioTrack;
import com.vktea.audio.catalog.VkAudioError;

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
        public final boolean libraryMode, totalKnown;
        public final String currentTitle, message;
        private Snapshot(AudioBatchQueue queue) {
            status = queue.status; total = queue.total; processed = queue.processed;
            saved = queue.saved; skipped = queue.skipped; failed = queue.failed;
            currentTitle = queue.currentTitle; message = queue.message;
            libraryMode = queue.libraryMode; totalKnown = queue.totalKnown;
        }
    }

    interface Request { void cancel(); }
    enum StartStatus { STARTED, ALREADY_SAVED, BUSY, INVALID }
    static final class StartResult {
        final StartStatus status;
        final Request request;
        StartResult(StartStatus status, @Nullable Request request) { this.status = status; this.request = request; }
    }
    interface Completion {
        void complete(boolean success, String message);
        default void unavailable() { complete(false, ""); }
    }
    interface PageCompletion { void success(LibraryPage page); void error(); }
    static final class LibraryPage {
        final int total, consumed;
        final List<VkAudioTrack> items;
        final boolean totalKnown;
        LibraryPage(int total, int consumed, List<VkAudioTrack> items, boolean totalKnown) {
            this.total = total; this.consumed = consumed; this.items = items; this.totalKnown = totalKnown;
        }
    }
    interface Backend {
        long session();
        boolean authorized();
        long freeBytes();
        boolean isSaved(String id);
        StartResult start(MediaItem item, long expectedSession, Completion callback);
        String text(int resource);
        default void openLibrary() { throw new UnsupportedOperationException(); }
        default Request loadLibraryPage(int offset, int count, long generation, PageCompletion callback) { throw new UnsupportedOperationException(); }
        default StartResult startLibraryTrack(VkAudioTrack track, long generation, Completion callback) {
            return start(track.toMediaItem(), generation, callback);
        }
        default void closeLibrary() { }
    }

    private static AudioBatchQueue instance;
    public static AudioBatchQueue get(Context context) {
        requireMain();
        if (instance == null) {
            Context app = context.getApplicationContext();
            instance = new AudioBatchQueue(new Backend() {
                private VkAudioRepository library;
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
                @Override public void openLibrary() { library = VkAudioRepository.create(app); }
                @Override public Request loadLibraryPage(int offset, int count, long generation, PageCompletion callback) {
                    synchronized (Session.class) {
                        if (Session.generation() != generation || !Session.isAuthorized(app) || library == null) {
                            callback.error(); return () -> { };
                        }
                        VkAudioRepository.Request request = library.getMyAudio(offset, count, new VkAudioRepository.Callback<VkAudioPage>() {
                            @Override public void onSuccess(VkAudioPage page) {
                                callback.success(new LibraryPage(page.totalCount, page.consumedCount, page.items, true));
                            }
                            @Override public void onError(VkAudioError error) { callback.error(); }
                        });
                        return request::cancel;
                    }
                }
                @Override public StartResult startLibraryTrack(VkAudioTrack track, long generation, Completion callback) {
                    synchronized (Session.class) {
                        if (Session.generation() != generation || !Session.isAuthorized(app))
                            return new StartResult(StartStatus.INVALID, null);
                        synchronized (AudioSources.class) {
                            AudioSources.rememberTracks(app, Collections.singletonList(track));
                            AudioOfflineCache.BatchStart result = AudioOfflineCache.startForLibrary(app, track.toMediaItem(), generation,
                                    (outcome, message) -> {
                                        if (outcome == AudioOfflineCache.BatchOutcome.UNAVAILABLE
                                                || outcome == AudioOfflineCache.BatchOutcome.SKIPPED_UNSUPPORTED) callback.unavailable();
                                        else callback.complete(outcome == AudioOfflineCache.BatchOutcome.SUCCESS, message);
                                    });
                            Request handle = result.request == null ? null : result.request::cancel;
                            return new StartResult(StartStatus.valueOf(result.status.name()), handle);
                        }
                    }
                }
                @Override public void closeLibrary() {
                    if (library != null) { library.close(); library = null; }
                }
            }, new Handler(Looper.getMainLooper()));
            Session.addChangeListener(instance::sessionChanged);
        }
        return instance;
    }

    private final Backend backend;
    private final Handler main;
    private final ArrayList<Listener> listeners = new ArrayList<>();
    private List<MediaItem> items = Collections.emptyList();
    private List<VkAudioTrack> libraryItems = Collections.emptyList();
    private boolean libraryMode, totalKnown = true, libraryOpen, pageInFlight, libraryLastPage;
    private int libraryOffset;
    static final int LIBRARY_PAGE_SIZE = 200;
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
        libraryMode = false; totalKnown = true;
        items = new ArrayList<>(distinct.values());
        total = items.size(); processed = saved = skipped = failed = index = 0;
        session = expectedSessionGeneration; currentTitle = message = ""; request = null;
        status = Status.RUNNING; long currentRun = ++run;
        publish();
        main.post(() -> advance(currentRun));
        return true;
    }

    /** Streams the current account's library one bounded page at a time. */
    public boolean startLibrary(long expectedSessionGeneration) {
        requireMain();
        if (status == Status.RUNNING || status == Status.CANCELLING || !backend.authorized()
                || backend.session() != expectedSessionGeneration) return false;
        try { backend.openLibrary(); libraryOpen = true; }
        catch (RuntimeException ignored) { return false; }
        if (!backend.authorized() || backend.session() != expectedSessionGeneration) {
            closeLibrary(); return false;
        }
        items = Collections.emptyList(); libraryItems = Collections.emptyList();
        libraryMode = true; totalKnown = false; libraryLastPage = false; pageInFlight = false;
        libraryOffset = total = processed = saved = skipped = failed = index = 0;
        session = expectedSessionGeneration; currentTitle = message = ""; request = null;
        status = Status.RUNNING; long currentRun = ++run;
        publish(); main.post(() -> advance(currentRun));
        return true;
    }

    public void cancel() {
        requireMain();
        if (status != Status.RUNNING) return;
        if (pageInFlight) {
            Request page = request;
            finish(Status.CANCELLED, "");
            if (page != null) page.cancel();
            return;
        }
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
                libraryMode = false; totalKnown = false;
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
    private void loadNextPage(long currentRun) {
        if (pageInFlight) return;
        pageInFlight = true;
        currentTitle = "";
        long currentAttempt = ++attempt;
        int offset = libraryOffset;
        publish();
        if (currentRun != run || status != Status.RUNNING) return;
        try {
            Request started = backend.loadLibraryPage(offset, LIBRARY_PAGE_SIZE, session, new PageCompletion() {
                @Override public void success(LibraryPage page) { main.post(() -> pageLoaded(currentRun, currentAttempt, offset, page)); }
                @Override public void error() { main.post(() -> pageFailed(currentRun, currentAttempt)); }
            });
            if (currentRun != run || status != Status.RUNNING || !pageInFlight) {
                if (started != null) started.cancel();
            } else if (started == null) {
                pageFailed(currentRun, currentAttempt);
            } else request = started;
        } catch (RuntimeException ignored) { pageFailed(currentRun, currentAttempt); }
    }
    private void pageFailed(long currentRun, long currentAttempt) {
        if (run != currentRun || attempt != currentAttempt || status != Status.RUNNING || !pageInFlight) return;
        request = null; pageInFlight = false;
        if (!currentSession()) { sessionChanged(); return; }
        failed++; finish(Status.FAILED, backend.text(R.string.audio_batch_library_page_error));
    }
    private void pageLoaded(long currentRun, long currentAttempt, int offset, LibraryPage page) {
        if (run != currentRun || attempt != currentAttempt || status != Status.RUNNING || !pageInFlight) return;
        request = null; pageInFlight = false;
        if (!currentSession()) { sessionChanged(); return; }
        if (page == null || page.items == null || page.consumed < 0 || page.consumed > LIBRARY_PAGE_SIZE
                || page.items.size() > page.consumed || (page.totalKnown && page.total < 0)
                || (long) offset + page.consumed > Integer.MAX_VALUE
                || (page.totalKnown && (long) offset + page.consumed > page.total)
                || (page.consumed == 0 && page.totalKnown && offset < page.total)) {
            failed++; finish(Status.FAILED, backend.text(R.string.audio_batch_library_page_error)); return;
        }
        int nextOffset = offset + page.consumed;
        libraryItems = new ArrayList<>();
        for (VkAudioTrack track : page.items) if (track != null) libraryItems.add(track);
        int unparsed = page.consumed - libraryItems.size();
        processed += unparsed; skipped += unparsed;
        index = 0; libraryOffset = nextOffset; totalKnown = page.totalKnown;
        if (totalKnown) total = page.total;
        libraryLastPage = page.totalKnown ? nextOffset >= page.total : page.consumed < LIBRARY_PAGE_SIZE;
        publish(); main.post(() -> advance(currentRun));
    }
    private void advance(long currentRun) {
        if (currentRun != run || status != Status.RUNNING) return;
        if (!currentSession()) { sessionChanged(); return; }
        if (libraryMode && index >= libraryItems.size()) {
            if (libraryLastPage) { finish(Status.COMPLETED, ""); return; }
            loadNextPage(currentRun); return;
        }
        if (!libraryMode && index >= items.size()) { finish(Status.COMPLETED, ""); return; }
        VkAudioTrack libraryTrack = libraryMode ? libraryItems.get(index) : null;
        MediaItem item = libraryMode ? libraryTrack.toMediaItem() : items.get(index);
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
            Completion completion = new Completion() {
                @Override public void complete(boolean ok, String text) { main.post(() -> completed(currentRun, currentAttempt, ok, false, text)); }
                @Override public void unavailable() { main.post(() -> completed(currentRun, currentAttempt, false, true, "")); }
            };
            StartResult result = libraryMode ? backend.startLibraryTrack(libraryTrack, session, completion)
                    : backend.start(item, session, completion);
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

    private void completed(long currentRun, long currentAttempt, boolean ok, boolean unavailable, String detail) {
        if (run != currentRun || attempt != currentAttempt || (status != Status.RUNNING && status != Status.CANCELLING)) return;
        request = null;
        if (!currentSession()) { sessionChanged(); return; }
        if (status == Status.CANCELLING) { finish(Status.CANCELLED, ""); return; }
        processed++; index++;
        if (unavailable && libraryMode) { skipped++; publish(); main.post(() -> advance(currentRun)); return; }
        if (!ok) { failed++; finish(Status.FAILED, detail == null ? "" : detail); return; }
        saved++; publish(); main.post(() -> advance(currentRun));
    }

    private void finish(Status result, String detail) {
        run++; status = result; message = detail; currentTitle = ""; request = null;
        items = Collections.emptyList(); libraryItems = Collections.emptyList(); pageInFlight = false;
        closeLibrary(); publish();
    }
    private void closeLibrary() {
        if (!libraryOpen) return;
        libraryOpen = false;
        try { backend.closeLibrary(); } catch (RuntimeException ignored) { }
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
