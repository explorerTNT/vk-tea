package com.vktea.friends;

import android.content.Context;
import android.os.Looper;
import com.vktea.auth.Session;
import androidx.annotation.NonNull;
import androidx.lifecycle.LiveData;
import androidx.lifecycle.MutableLiveData;
import androidx.lifecycle.ViewModel;
import androidx.lifecycle.ViewModelProvider;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Objects;

/** Retains the complete list and local filters; only explicit loading methods reach the repository. */
public final class FriendsViewModel extends ViewModel {
    public static final class State {
        public final List<Friend> items, visibleItems;
        public final String query;
        public final boolean onlineOnly, loading, refreshing, loaded;
        public final boolean fromCache;
        public final long cacheTime;
        public final FriendsError error;
        public final int totalCount, onlineCount;
        private State(FriendsViewModel model) {
            items = model.items; query = model.query; onlineOnly = model.onlineOnly;
            loading = model.loading; refreshing = model.loading && model.loaded; loaded = model.loaded; error = model.error;
            fromCache = model.fromCache; cacheTime = model.cacheTime;
            totalCount = items.size();
            int count = 0;
            List<Friend> visible = new ArrayList<>();
            String needle = normalized(query).trim();
            for (Friend row : items) {
                if (!fromCache && row.online) count++;
                if ((!onlineOnly || row.online) && normalized(row.name).contains(needle)) visible.add(row);
            }
            onlineCount = count;
            visible.sort(Comparator.comparing((Friend row) -> normalized(row.firstName))
                    .thenComparing(row -> normalized(row.lastName)).thenComparingLong(row -> row.id));
            visibleItems = Collections.unmodifiableList(visible);
        }
    }
    public static final class Factory implements ViewModelProvider.Factory {
        private final Context application;
        public Factory(Context context) { application = context.getApplicationContext(); }
        @NonNull @Override public <T extends ViewModel> T create(@NonNull Class<T> type) {
            if (!type.isAssignableFrom(FriendsViewModel.class)) throw new IllegalArgumentException("Unsupported ViewModel");
            return type.cast(new FriendsViewModel(application, FriendsRepository.create(application),
                    new AsyncFriendsSnapshotStore(application)));
        }
    }
    private final FriendsRepository repository;
    private final android.app.Application context;
    private final FriendsSnapshotStore snapshots;
    private final MutableLiveData<State> state = new MutableLiveData<>();
    private List<Friend> items = Collections.emptyList();
    private String query = "";
    private boolean onlineOnly, loading, loaded, cleared;
    private boolean fromCache, liveAccepted;
    private long cacheTime, sessionGeneration;
    private String sessionUser;
    private FriendsError error;
    private long generation;
    private FriendsRepository.Request request;

    public FriendsViewModel(FriendsRepository repository) { this(null, repository, null); }
    FriendsViewModel(Context context, FriendsRepository repository, FriendsSnapshotStore snapshots) {
        this.context = context == null ? null : (android.app.Application) context.getApplicationContext();
        this.repository = repository; this.snapshots = snapshots;
        if (this.context != null) {
            Session.Snapshot session = Session.snapshot(this.context);
            sessionGeneration = session.generation; sessionUser = session.userId;
        }
        publish();
    }
    public LiveData<State> state() { return state; }
    public State getCurrentState() { return state.getValue(); }
    public boolean isCurrentSession() {
        if (context == null) return true;
        Session.Snapshot now = Session.snapshot(context);
        return now.generation == sessionGeneration && Objects.equals(now.userId, sessionUser)
                && now.token != null && !now.token.isEmpty();
    }
    public void sessionChanged() {
        requireMain();
        if (context == null || cleared) return;
        Session.Snapshot now = Session.snapshot(context);
        if (now.generation == sessionGeneration && Objects.equals(now.userId, sessionUser)) return;
        generation++;
        if (request != null) request.cancel();
        request = null; loading = loaded = fromCache = liveAccepted = false;
        items = Collections.emptyList(); error = null; cacheTime = 0; onlineOnly = false;
        sessionGeneration = now.generation; sessionUser = now.userId;
        publish();
    }
    public void ensureLoaded() { requireMain(); sessionChanged(); if (!loaded && !loading && error == null) load(); }
    public void refresh() { requireMain(); sessionChanged(); if (!loading) load(); }
    public void retry() { requireMain(); sessionChanged(); if (!loading && error != null) load(); }
    public void setQuery(String value) {
        requireMain(); if (cleared) return;
        String next = value == null ? "" : value;
        if (!next.equals(query)) { query = next; publish(); }
    }
    public void setOnlineOnly(boolean value) {
        requireMain();
        if (fromCache && value) { publish(); return; }
        if (!cleared && onlineOnly != value) { onlineOnly = value; publish(); }
    }
    private void load() {
        if (cleared) return;
        long requested = ++generation;
        long sourceSession = sessionGeneration;
        String sourceUser = sessionUser;
        boolean sourceAuthorized = isCurrentSession();
        loading = true; error = null; publish();
        if (!loaded && !liveAccepted && snapshots != null && sourceAuthorized) {
            snapshots.read(sourceUser, sourceSession, snapshot -> {
                if (!currentSession(sourceSession, sourceUser, sourceAuthorized) || generation != requested || liveAccepted
                        || snapshot == null || error != null && !canUseCache(error)) return;
                items = snapshot.friends; cacheTime = snapshot.savedAt; fromCache = loaded = true;
                onlineOnly = false; publish();
            });
        }
        if (snapshots != null && sourceAuthorized) snapshots.beginNetworkLoad(sourceUser, sourceSession);
        FriendsRepository.Request started = repository.load(new FriendsRepository.Callback<List<Friend>>() {
            @Override public void success(List<Friend> result) {
                if (!current(requested) || !currentSession(sourceSession, sourceUser, sourceAuthorized)) return;
                request = null; loading = false; loaded = true;
                LinkedHashMap<Long, Friend> unique = new LinkedHashMap<>();
                for (Friend row : result) if (row != null && row.id > 0) unique.putIfAbsent(row.id, row);
                items = Collections.unmodifiableList(new ArrayList<>(unique.values()));
                fromCache = false; cacheTime = 0; liveAccepted = true; publish();
                if (snapshots != null && isCurrentSession()) snapshots.write(sourceUser, sourceSession, items);
            }
            @Override public void error(FriendsError failure) {
                if (!current(requested) || !currentSession(sourceSession, sourceUser, sourceAuthorized)) return;
                request = null; loading = false; error = failure;
                if (failure.kind == FriendsError.Kind.AUTH || failure.kind == FriendsError.Kind.ACCESS) {
                    items = Collections.emptyList(); loaded = false; fromCache = false; cacheTime = 0; liveAccepted = false;
                    if (snapshots != null) snapshots.invalidate(sourceUser, sourceSession);
                } else if (fromCache && !canUseCache(failure)) {
                    items = Collections.emptyList(); loaded = false; fromCache = false; cacheTime = 0;
                }
                publish();
            }
        });
        if (current(requested)) request = started;
    }
    private boolean current(long requested) { return !cleared && loading && generation == requested; }
    private boolean currentSession(long expected, String user, boolean requiredAuth) {
        if (context == null) return true;
        Session.Snapshot now = Session.snapshot(context);
        return now.generation == expected && Objects.equals(user, now.userId)
                && (!requiredAuth || now.token != null && !now.token.isEmpty());
    }
    private static boolean canUseCache(FriendsError failure) {
        return failure.kind == FriendsError.Kind.NETWORK || failure.kind == FriendsError.Kind.RATE_LIMITED
                || failure.kind == FriendsError.Kind.HTTP && failure.httpStatus >= 500;
    }
    private void publish() { if (!cleared) state.setValue(new State(this)); }
    private static String normalized(String value) { return value.toLowerCase(Locale.ROOT).replace('ё', 'е'); }
    private static void requireMain() {
        if (Looper.myLooper() != Looper.getMainLooper()) throw new IllegalStateException("Friends state must be changed on main");
    }
    @Override protected void onCleared() {
        cleared = true; generation++;
        if (request != null) request.cancel();
        if (snapshots != null) snapshots.close();
        repository.close(); super.onCleared();
    }
}
