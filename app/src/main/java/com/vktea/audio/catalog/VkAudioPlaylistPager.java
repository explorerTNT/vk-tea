package com.vktea.audio.catalog;

import com.vktea.auth.Session;

import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.function.LongSupplier;

/** One visible picker owns one pager. It never crosses account/session boundaries. */
public final class VkAudioPlaylistPager implements AutoCloseable {
    public static final int PAGE_SIZE = 100;

    public interface Loader {
        VkAudioRepository.Request load(int offset, int count, VkAudioRepository.Callback<VkAudioPlaylistPage> callback);
    }
    public interface Listener { void changed(State state); }
    public static final class State {
        public final List<VkAudioPlaylist> items;
        public final int nextOffset;
        public final boolean loading, hasMore, sessionChanged;
        public final VkAudioError error;

        private State(List<VkAudioPlaylist> items, int nextOffset, boolean loading, boolean hasMore,
                      boolean sessionChanged, VkAudioError error) {
            this.items = Collections.unmodifiableList(new ArrayList<>(items));
            this.nextOffset = nextOffset;
            this.loading = loading;
            this.hasMore = hasMore;
            this.sessionChanged = sessionChanged;
            this.error = error;
        }
    }

    private final Loader loader;
    private final LongSupplier sessionGeneration;
    private final long initialSession;
    private final Listener listener;
    private State state = new State(Collections.emptyList(), 0, false, true, false, null);
    private VkAudioRepository.Request request;
    private boolean closed;
    private long generation;

    public VkAudioPlaylistPager(Loader loader, LongSupplier sessionGeneration, Listener listener) {
        this.loader = loader;
        this.sessionGeneration = sessionGeneration;
        this.initialSession = sessionGeneration.getAsLong();
        this.listener = listener;
    }

    public State state() { return state; }
    public boolean isCurrentSession() { return !closed && sessionGeneration.getAsLong() == initialSession; }

    public void loadNext() {
        if (closed || state.loading || !state.hasMore) return;
        if (!isCurrentSession()) { invalidateSession(); return; }
        final State previous = state;
        final int offset = previous.nextOffset;
        final long requestGeneration = ++generation;
        publish(new State(previous.items, offset, true, true, false, null));
        synchronized (Session.class) {
        if (!current(requestGeneration)) return;
        if (!isCurrentSession()) { invalidateSession(); return; }
        VkAudioRepository.Request started = loader.load(offset, PAGE_SIZE, new VkAudioRepository.Callback<VkAudioPlaylistPage>() {
            @Override public void onSuccess(VkAudioPlaylistPage page) {
                synchronized (Session.class) {
                if (!current(requestGeneration)) return;
                if (!isCurrentSession()) { invalidateSession(); return; }
                request = null;
                if (page.consumedCount == 0 && page.totalCount > offset) {
                    publish(new State(previous.items, offset, false, true, false,
                            new VkAudioError(VkAudioError.Kind.MALFORMED_RESPONSE)));
                    return;
                }
                LinkedHashMap<String, VkAudioPlaylist> unique = new LinkedHashMap<>();
                for (VkAudioPlaylist row : previous.items) unique.put(row.ownerId + ":" + row.id, row);
                for (VkAudioPlaylist row : page.items) if (row != null) unique.put(row.ownerId + ":" + row.id, row);
                int next = (int) Math.min(Integer.MAX_VALUE, (long) offset + page.consumedCount);
                boolean more = page.consumedCount > 0 && next > offset && (page.totalCount >= 0
                        ? next < page.totalCount : page.consumedCount >= PAGE_SIZE);
                publish(new State(new ArrayList<>(unique.values()), next, false, more, false, null));
                }
            }
            @Override public void onError(VkAudioError error) {
                synchronized (Session.class) {
                if (!current(requestGeneration)) return;
                if (!isCurrentSession()) { invalidateSession(); return; }
                request = null;
                publish(new State(previous.items, offset, false, true, false, error));
                }
            }
        });
        if (current(requestGeneration) && state.loading) request = started;
        }
    }

    public void invalidateSession() {
        if (closed) return;
        generation++;
        if (request != null) request.cancel();
        request = null;
        publish(new State(Collections.emptyList(), 0, false, false, true, null));
    }

    private boolean current(long value) { return !closed && generation == value; }
    private void publish(State value) { state = value; listener.changed(value); }
    @Override public void close() {
        if (closed) return;
        closed = true;
        generation++;
        if (request != null) request.cancel();
        request = null;
    }
}
