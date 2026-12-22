package com.vktea.audio;

import android.content.Context;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;

import androidx.annotation.MainThread;
import androidx.annotation.Nullable;
import androidx.media3.common.MediaItem;
import androidx.media3.common.MediaMetadata;

import com.vktea.auth.Session;
import com.vktea.pin.PinGuard;

import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.concurrent.Executor;
import java.util.concurrent.Executors;

/** An explicit, session-bound sequence of saves using the same offline cache as the player. */
@androidx.annotation.OptIn(markerClass = androidx.media3.common.util.UnstableApi.class)
public final class AudioBatchDownload {
    public static final int MAX_ITEMS = 200;
    public enum StartResult { STARTED, QUEUED, DUPLICATE, BUSY, EMPTY, TOO_MANY, AUTH }
    public enum EntryStatus { WAITING, DOWNLOADING, SAVED, ALREADY_SAVED, FAILED, CANCELLED }
    public interface Listener { void onChanged(State state); }

    public static final class Entry {
        public final String mediaId, title, artist, error;
        public final EntryStatus status;
        Entry(String id, String title, String artist, EntryStatus status, String error) {
            this.mediaId = id; this.title = title; this.artist = artist;
            this.status = status; this.error = error;
        }
    }

    public static final class State {
        public final boolean running;
        public final int total, completed, saved, alreadySaved, failed, cancelled;
        public final String currentTitle;
        public final List<Entry> entries;
        State(boolean running, List<Entry> input) {
            this.running = running;
            entries = Collections.unmodifiableList(new ArrayList<>(input));
            int done = 0, ok = 0, existing = 0, bad = 0, canceled = 0;
            String title = "";
            for (Entry entry : entries) {
                switch (entry.status) {
                    case DOWNLOADING: title = entry.title; break;
                    case SAVED: done++; ok++; break;
                    case ALREADY_SAVED: done++; existing++; break;
                    case FAILED: done++; bad++; break;
                    case CANCELLED: done++; canceled++; break;
                    default: break;
                }
            }
            total = entries.size(); completed = done; saved = ok; alreadySaved = existing;
            failed = bad; cancelled = canceled; currentTitle = title;
        }
    }

    interface Handle { void cancel(); }
    interface Reservation { void close(); }
    interface Finished { void complete(boolean success, AudioOfflineCache.FailureReason reason); }
    interface Backend {
        @Nullable Reservation reserve(Context app, long expectedGeneration);
        boolean isSaved(Context app, String id);
        @Nullable Handle start(Context app, MediaItem item, Reservation reservation, Finished callback);
    }

    private static final Handler MAIN = new Handler(Looper.getMainLooper());
    private static final Executor CHECKER = Executors.newSingleThreadExecutor();
    private static final class CacheReservation implements Reservation {
        final AudioOfflineCache.BatchReservation value;
        CacheReservation(AudioOfflineCache.BatchReservation value) { this.value = value; }
        @Override public void close() { value.close(); }
    }
    private static final Backend OFFLINE = new Backend() {
        @Override public Reservation reserve(Context app, long expectedGeneration) {
            AudioOfflineCache.BatchReservation reservation = AudioOfflineCache.reserveBatch(app, expectedGeneration);
            return reservation == null ? null : new CacheReservation(reservation);
        }
        @Override public boolean isSaved(Context app, String id) { return AudioOfflineCache.isSaved(app, id); }
        @Override public Handle start(Context app, MediaItem item, Reservation reservation, Finished callback) {
            AudioOfflineCache.DownloadRequest request = AudioOfflineCache.startDownload(app, item,
                    (AudioOfflineCache.DetailedCallback) (success, reason, message) -> callback.complete(success, reason),
                    ((CacheReservation) reservation).value);
            return request == null ? null : request::cancel;
        }
    };
    private static final Engine ENGINE = new Engine(OFFLINE, CHECKER, MAIN::post);
    private static final Runnable PIN_CHANGED = ENGINE::pinStateChanged;
    static { Session.addChangeListener(ENGINE::sessionChanged); PinGuard.addLockListener(PIN_CHANGED); PinGuard.addUnlockListener(PIN_CHANGED); }
    private AudioBatchDownload() { }

    @MainThread public static StartResult start(Context context, List<MediaItem> items) {
        return start(context, items, Session.generation());
    }
    @MainThread public static StartResult start(Context context, List<MediaItem> items, long expectedGeneration) {
        PinGuard.addLockListener(PIN_CHANGED);
        PinGuard.addUnlockListener(PIN_CHANGED);
        return ENGINE.start(context, items, expectedGeneration);
    }
    @MainThread public static void cancel(Context context) { cancel(context, Session.generation()); }
    @MainThread public static void cancel(Context context, long expectedGeneration) {
        ENGINE.cancel(expectedGeneration);
    }
    @MainThread public static void cancelItem(String mediaId, long expectedGeneration) {
        ENGINE.cancelItem(mediaId, expectedGeneration);
    }
    @MainThread public static State state() { return ENGINE.state(); }
    @Nullable @MainThread public static EntryStatus status(String mediaId) {
        List<Entry> values = state().entries;
        for (int i = values.size() - 1; i >= 0; i--) {
            if (values.get(i).mediaId.equals(mediaId)) return values.get(i).status;
        }
        return null;
    }
    @MainThread public static void observe(Listener listener) { ENGINE.observe(listener); }
    @MainThread public static void removeListener(Listener listener) { ENGINE.removeListener(listener); }

    /** Main-thread state machine; filesystem queries run on a separate executor. */
    static final class Engine {
        private final Backend backend;
        private final Executor checker, main;
        private final Set<Listener> listeners = new LinkedHashSet<>();
        private final List<MediaItem> items = new ArrayList<>();
        private final List<Entry> entries = new ArrayList<>();
        // Only the process Application is retained while a batch is running, never an Activity.
        private android.app.Application app;
        private android.app.Application guardApp;
        private long generation = Long.MIN_VALUE, run;
        private boolean running, cancelRequested;
        private boolean cancelCurrentRequested;
        private long pinEpoch;
        private int current = -1;
        private Handle active;
        private Reservation reservation;

        Engine(Backend backend, Executor checker, Executor main) {
            this.backend = backend; this.checker = checker; this.main = main;
        }

        StartResult start(Context context, List<MediaItem> requested, long expectedGeneration) {
            if (invalidateIfStale()) publish();
            Context applicationContext = context.getApplicationContext();
            if (!(applicationContext instanceof android.app.Application)) return StartResult.AUTH;
            android.app.Application application = (android.app.Application) applicationContext;
            long requestedPinEpoch = PinGuard.operationEpoch();
            Session.Snapshot snapshot = Session.snapshot(application);
            if (snapshot.generation != expectedGeneration || snapshot.token == null || snapshot.token.isEmpty()
                    || snapshot.userId == null || snapshot.userId.isEmpty()
                    || !PinGuard.operationAllowed(application, requestedPinEpoch)) return StartResult.AUTH;
            LinkedHashMap<String, MediaItem> unique = new LinkedHashMap<>();
            if (requested != null) for (MediaItem item : requested) {
                if (!VkAudioIds.isVk(item)) continue;
                if (!unique.containsKey(item.mediaId)) unique.put(item.mediaId, safeItem(application, item));
                if (unique.size() > MAX_ITEMS) return StartResult.TOO_MANY;
            }
            if (unique.isEmpty()) return StartResult.EMPTY;
            if (running) {
                if (cancelRequested) return StartResult.BUSY;
                synchronized (Session.class) {
                    if (generation != expectedGeneration || generation != Session.generation()
                            || !PinGuard.operationAllowed(application, requestedPinEpoch)) return StartResult.AUTH;
                    for (Entry entry : entries) {
                        if (entry.status != EntryStatus.FAILED && entry.status != EntryStatus.CANCELLED)
                            unique.remove(entry.mediaId);
                    }
                    if (unique.isEmpty()) return StartResult.DUPLICATE;
                    if (entries.size() + unique.size() > MAX_ITEMS) return StartResult.TOO_MANY;
                    for (MediaItem item : unique.values()) {
                        items.add(item);
                        entries.add(new Entry(item.mediaId, AudioUi.title(app, item), AudioUi.artist(app, item), EntryStatus.WAITING, ""));
                    }
                }
                publish();
                return StartResult.QUEUED;
            }
            // Session mutations acquire this monitor too; do not install a queue for an old account.
            synchronized (Session.class) {
                Session.Snapshot now = Session.snapshot(application);
                if (now.generation != expectedGeneration || now.token == null || now.token.isEmpty()
                        || now.userId == null || now.userId.isEmpty()
                        || !PinGuard.operationAllowed(application, requestedPinEpoch)) return StartResult.AUTH;
                Reservation acquired = backend.reserve(application, expectedGeneration);
                if (acquired == null) return StartResult.BUSY;
                if (!PinGuard.operationAllowed(application, requestedPinEpoch)) { acquired.close(); return StartResult.AUTH; }
                run++; generation = expectedGeneration; app = application; current = -1;
                active = null; reservation = acquired; running = true; cancelRequested = false; cancelCurrentRequested = false;
                guardApp = application; pinEpoch = requestedPinEpoch;
                items.clear(); entries.clear();
                for (MediaItem item : unique.values()) {
                    items.add(item);
                    entries.add(new Entry(item.mediaId, AudioUi.title(app, item), AudioUi.artist(app, item), EntryStatus.WAITING, ""));
                }
            }
            publish();
            main.execute(this::advance);
            return StartResult.STARTED;
        }

        private static MediaItem safeItem(Context context, MediaItem item) {
            Bundle extras = new Bundle(); extras.putLong(AudioUi.EXTRA_DURATION_MS, AudioUi.duration(item));
            return new MediaItem.Builder().setMediaId(item.mediaId).setMediaMetadata(new MediaMetadata.Builder()
                    .setTitle(AudioUi.title(context, item)).setArtist(AudioUi.artist(context, item))
                    .setIsPlayable(true).setMediaType(MediaMetadata.MEDIA_TYPE_MUSIC).setExtras(extras).build()).build();
        }

        void observe(Listener listener) {
            if (listener == null) return;
            State value;
            boolean changed;
            synchronized (Session.class) {
                changed = invalidateIfStale();
                listeners.add(listener);
                value = snapshot();
            }
            if (changed) publish(); else listener.onChanged(value);
        }
        void removeListener(Listener listener) { listeners.remove(listener); }
        State state() {
            State value;
            boolean changed;
            synchronized (Session.class) { changed = invalidateIfStale(); value = snapshot(); }
            if (changed) publish();
            return value;
        }

        void cancel(long expectedGeneration) {
            boolean changed = false;
            synchronized (Session.class) {
                if (invalidateIfStale()) changed = true;
                else if (running && expectedGeneration == generation && generation == Session.generation()
                        && (guardApp == null || PinGuard.operationAllowed(guardApp, pinEpoch))) {
                    cancelRequested = true;
                    for (int i = 0; i < entries.size(); i++) if (entries.get(i).status == EntryStatus.WAITING)
                        replace(i, EntryStatus.CANCELLED, "");
                    if (active != null) {
                        active.cancel();
                    } else {
                        if (current >= 0 && entries.get(current).status == EntryStatus.DOWNLOADING)
                            replace(current, EntryStatus.CANCELLED, "");
                        current = -1; running = false; items.clear(); app = null; releaseReservation();
                    }
                    changed = true;
                }
            }
            if (changed) publish();
        }

        void sessionChanged() { if (invalidateIfStale()) publish(); }

        void pinStateChanged() { if (invalidateIfStale()) publish(); }

        void cancelItem(String mediaId, long expectedGeneration) {
            boolean changed = false, advanceQueue = false;
            synchronized (Session.class) {
                if (invalidateIfStale()) changed = true;
                else if (running && !cancelRequested && expectedGeneration == generation
                        && expectedGeneration == Session.generation() && mediaId != null
                        && (guardApp == null || PinGuard.operationAllowed(guardApp, pinEpoch))) {
                    for (int i = 0; i < entries.size(); i++) {
                        Entry entry = entries.get(i);
                        if (!mediaId.equals(entry.mediaId)) continue;
                        if (entry.status == EntryStatus.WAITING) {
                            replace(i, EntryStatus.CANCELLED, ""); changed = true; break;
                        }
                        if (entry.status == EntryStatus.DOWNLOADING && i == current) {
                            if (active == null) {
                                replace(i, EntryStatus.CANCELLED, ""); current = -1; advanceQueue = true;
                            } else {
                                cancelCurrentRequested = true;
                                active.cancel();
                            }
                            changed = true;
                            break;
                        }
                    }
                }
            }
            if (changed) publish();
            if (advanceQueue) main.execute(this::advance);
        }

        private boolean invalidateIfStale() {
            if (generation == Long.MIN_VALUE) return false;
            if (generation == Session.generation() && (guardApp == null
                    || PinGuard.operationAllowed(guardApp, pinEpoch))) return false;
            run++;
            if (active != null) active.cancel();
            active = null; current = -1; running = false; cancelRequested = false; cancelCurrentRequested = false;
            items.clear(); entries.clear(); app = null; guardApp = null; generation = Long.MIN_VALUE; releaseReservation();
            return true;
        }

        private void advance() {
            if (invalidateIfStale()) { publish(); return; }
            if (!running || cancelRequested || current >= 0) return;
            int next = -1;
            for (int i = 0; i < entries.size(); i++) if (entries.get(i).status == EntryStatus.WAITING) { next = i; break; }
            if (next < 0) { running = false; current = -1; items.clear(); app = null; releaseReservation(); publish(); return; }
            final long epoch = run;
            current = next; replace(next, EntryStatus.DOWNLOADING, ""); publish();
            if (invalidateIfStale()) { publish(); return; }
            if (!running || cancelRequested || run != epoch || current != next) return;
            final int index = next; final Context context = app;
            final String id = entries.get(index).mediaId;
            checker.execute(() -> {
                Boolean saved;
                try { saved = backend.isSaved(context, id); } catch (RuntimeException failure) { saved = null; }
                Boolean result = saved;
                main.execute(() -> checked(epoch, index, result));
            });
        }

        private void checked(long epoch, int index, Boolean saved) {
            if (invalidateIfStale()) { publish(); return; }
            if (!running || cancelRequested || run != epoch || current != index) return;
            if (saved == null) { finishItem(index, false, AudioOfflineCache.FailureReason.OTHER); return; }
            if (saved) {
                replace(index, EntryStatus.ALREADY_SAVED, ""); current = -1; publish(); main.execute(this::advance); return;
            }
            // A session must not change between the last check and the cache's
            // own session snapshot, or an old selection could enter a new account.
            boolean stale, failed = false;
            synchronized (Session.class) {
                stale = invalidateIfStale();
                if (!stale && (!running || cancelRequested || run != epoch || current != index)) return;
                try {
                    if (!stale) active = backend.start(app, items.get(index), reservation, (success, reason) ->
                                main.execute(() -> delivered(epoch, index, success, reason)));
                } catch (RuntimeException failure) {
                    failed = true;
                }
            }
            if (stale) publish();
            else if (failed) finishItem(index, false, AudioOfflineCache.FailureReason.OTHER);
        }

        private void delivered(long epoch, int index, boolean success, AudioOfflineCache.FailureReason reason) {
            if (invalidateIfStale()) { publish(); return; }
            if (!running || run != epoch || current != index) return;
            active = null;
            if (cancelRequested) {
                // Cancellation can arrive after the backend has already committed the file
                // or encountered an error but before its callback reaches the main thread.
                AudioOfflineCache.FailureReason outcome = reason == null ? AudioOfflineCache.FailureReason.OTHER : reason;
                EntryStatus status = success ? EntryStatus.SAVED
                        : outcome == AudioOfflineCache.FailureReason.CANCELLED ? EntryStatus.CANCELLED : EntryStatus.FAILED;
                replace(index, status, status == EntryStatus.FAILED ? error(outcome) : "");
                current = -1; running = false; items.clear(); app = null; releaseReservation(); publish(); return;
            }
            if (cancelCurrentRequested) {
                cancelCurrentRequested = false;
                EntryStatus status = success ? EntryStatus.SAVED
                        : reason == AudioOfflineCache.FailureReason.CANCELLED ? EntryStatus.CANCELLED : EntryStatus.FAILED;
                replace(index, status, status == EntryStatus.FAILED ? error(reason) : "");
                current = -1; publish(); main.execute(this::advance); return;
            }
            finishItem(index, success, reason == null ? AudioOfflineCache.FailureReason.OTHER : reason);
        }

        private void finishItem(int index, boolean success, AudioOfflineCache.FailureReason reason) {
            boolean stop = reason == AudioOfflineCache.FailureReason.BUSY
                    || reason == AudioOfflineCache.FailureReason.STORAGE_FULL
                    || reason == AudioOfflineCache.FailureReason.RATE_LIMITED
                    || reason == AudioOfflineCache.FailureReason.NETWORK
                    || reason == AudioOfflineCache.FailureReason.AUTH
                    || reason == AudioOfflineCache.FailureReason.ACCESS
                    || reason == AudioOfflineCache.FailureReason.CANCELLED;
            replace(index, success ? EntryStatus.SAVED : EntryStatus.FAILED, success ? "" : error(reason));
            current = -1;
            if (stop && !success) {
                for (int i = 0; i < entries.size(); i++) if (entries.get(i).status == EntryStatus.WAITING)
                    replace(i, EntryStatus.CANCELLED, "");
                running = false; items.clear(); app = null; releaseReservation();
            }
            publish();
            if (running) main.execute(this::advance);
        }

        private static String error(AudioOfflineCache.FailureReason reason) {
            switch (reason) {
                case BUSY: return "Хранилище занято";
                case STORAGE_FULL: return "Офлайн-хранилище заполнено";
                case RATE_LIMITED: return "VK ограничил частоту запросов";
                case NETWORK: return "Не удалось подключиться к сети";
                case AUTH: return "Сессия недоступна";
                case ACCESS: return "VK отказал в доступе";
                case CANCELLED: return "Загрузка отменена";
                case UNAVAILABLE: return "Аудиозапись недоступна";
                default: return "Не удалось сохранить аудиозапись";
            }
        }
        private void replace(int index, EntryStatus status, String error) {
            Entry old = entries.get(index);
            entries.set(index, new Entry(old.mediaId, old.title, old.artist, status, error));
        }
        private void releaseReservation() {
            if (reservation == null) return;
            Reservation release = reservation; reservation = null; release.close();
        }
        private State snapshot() {
            return guardApp != null && PinGuard.isLocked(guardApp)
                    ? new State(false, Collections.emptyList()) : new State(running, entries);
        }
        private void publish() {
            for (Listener listener : new ArrayList<>(listeners)) {
                if (!listeners.contains(listener)) continue;
                State value;
                synchronized (Session.class) { invalidateIfStale(); value = snapshot(); }
                listener.onChanged(value);
            }
        }
    }
}
