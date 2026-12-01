package com.vktea.groups;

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
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Objects;

/** Retains a complete snapshot in API order and filters it without further requests. */
public final class GroupsViewModel extends ViewModel {
    public static final class State {
        public final List<Group> items, visibleItems;
        public final String query;
        public final boolean managementOnly, loading, refreshing, loaded;
        public final boolean fromCache;
        public final long cacheTime;
        public final GroupsError error;
        public final int totalCount, managementCount;
        private State(GroupsViewModel model) {
            items = model.items; query = model.query; managementOnly = model.managementOnly;
            loading = model.loading; refreshing = model.loading && model.loaded; loaded = model.loaded; error = model.error;
            fromCache = model.fromCache; cacheTime = model.cacheTime;
            totalCount = items.size();
            int count = 0;
            List<Group> visible = new ArrayList<>();
            String needle = normalized(query).trim();
            for (Group row : items) {
                if (row.isManaged()) count++;
                if ((!managementOnly || row.isManaged())
                        && (normalized(row.name).contains(needle) || normalized(row.screenName).contains(needle))) visible.add(row);
            }
            managementCount = count;
            visibleItems = Collections.unmodifiableList(visible);
        }
    }
    public static final class Factory implements ViewModelProvider.Factory {
        private final Context application;
        public Factory(Context context) { application = context.getApplicationContext(); }
        @NonNull @Override public <T extends ViewModel> T create(@NonNull Class<T> type) {
            if (!type.isAssignableFrom(GroupsViewModel.class)) throw new IllegalArgumentException("Unsupported ViewModel");
            return type.cast(new GroupsViewModel(application, GroupsRepository.create(application), new AsyncGroupsSnapshotStore(application)));
        }
    }
    private final GroupsRepository repository;
    private final Context context;
    private final GroupsSnapshotStore snapshots;
    private final MutableLiveData<State> state = new MutableLiveData<>();
    private List<Group> items = Collections.emptyList();
    private String query = "";
    private boolean managementOnly, loading, loaded, cleared;
    private boolean fromCache, liveAccepted;
    private long cacheTime, liveTime, sessionGeneration;
    private String sessionUser;
    private GroupsError error;
    private long generation;
    private GroupsRepository.Request request;

    public GroupsViewModel(GroupsRepository repository) { this(null, repository, null); }
    GroupsViewModel(Context context, GroupsRepository repository, GroupsSnapshotStore snapshots) {
        this.context = context == null ? null : context.getApplicationContext();
        this.repository = repository; this.snapshots = snapshots;
        if (this.context != null) {
            Session.Snapshot s = Session.snapshot(this.context);
            sessionGeneration = s.generation; sessionUser = s.userId;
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
        requireMain(); if (context == null || cleared) return;
        Session.Snapshot now = Session.snapshot(context);
        if (now.generation == sessionGeneration && Objects.equals(now.userId, sessionUser)) return;
        generation++; if (request != null) request.cancel(); request = null;
        items = Collections.emptyList(); loading = loaded = fromCache = liveAccepted = false;
        managementOnly = false; error = null; cacheTime = liveTime = 0;
        sessionGeneration = now.generation; sessionUser = now.userId; publish();
    }
    public void ensureLoaded() { requireMain(); sessionChanged(); if (!loaded && !loading && error == null) load(); }
    public void refresh() { requireMain(); sessionChanged(); if (!loading) load(); }
    public void retry() { requireMain(); sessionChanged(); if (!loading && error != null) load(); }
    public void setQuery(String value) {
        requireMain(); if (cleared) return;
        String next = value == null ? "" : value;
        if (!next.equals(query)) { query = next; publish(); }
    }
    public void setManagementOnly(boolean value) {
        requireMain(); if (fromCache && value) return;
        if (!cleared && managementOnly != value) { managementOnly = value; publish(); }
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
                items = snapshot.groups; cacheTime = snapshot.savedAt; fromCache = loaded = true;
                managementOnly = false; publish();
            });
        }
        if (snapshots != null && sourceAuthorized) snapshots.beginNetworkLoad(sourceUser, sourceSession);
        GroupsRepository.Request started = repository.load(new GroupsRepository.Callback<List<Group>>() {
            @Override public void success(List<Group> result) {
                if (!current(requested) || !currentSession(sourceSession, sourceUser, sourceAuthorized)) return;
                request = null; loading = false; loaded = true;
                LinkedHashMap<Long, Group> unique = new LinkedHashMap<>();
                for (Group row : result) if (row != null && row.id > 0) unique.putIfAbsent(row.id, row);
                items = Collections.unmodifiableList(new ArrayList<>(unique.values()));
                fromCache = false; cacheTime = 0; liveTime = System.currentTimeMillis(); liveAccepted = true; publish();
                if (snapshots != null && isCurrentSession()) snapshots.write(sourceUser, sourceSession, items);
            }
            @Override public void error(GroupsError failure) {
                if (!current(requested) || !currentSession(sourceSession, sourceUser, sourceAuthorized)) return;
                request = null; loading = false; error = failure;
                if (failure.kind == GroupsError.Kind.AUTH || failure.kind == GroupsError.Kind.ACCESS) {
                    items = Collections.emptyList(); loaded = fromCache = liveAccepted = false; cacheTime = 0;
                    if (snapshots != null) snapshots.invalidate(sourceUser, sourceSession);
                } else if (loaded && !fromCache && canUseCache(failure)) {
                    long now = System.currentTimeMillis();
                    if (liveTime <= 0 || now < liveTime || now - liveTime > GroupsDiskCache.TTL_MS) {
                        items = Collections.emptyList(); loaded = liveAccepted = false;
                    } else {
                        List<Group> stale = new ArrayList<>();
                        for (Group group : items) stale.add(new Group(group.id, group.name, "", "", "", "", 0, false, 0, -1, false));
                        items = Collections.unmodifiableList(stale);
                        fromCache = true; cacheTime = liveTime; managementOnly = false;
                    }
                } else if (fromCache && (!canUseCache(failure) || cacheTime <= 0
                        || System.currentTimeMillis() < cacheTime
                        || System.currentTimeMillis() - cacheTime > GroupsDiskCache.TTL_MS)) {
                    items = Collections.emptyList(); loaded = fromCache = false; cacheTime = 0;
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
    private static boolean canUseCache(GroupsError failure) {
        return failure.kind == GroupsError.Kind.NETWORK || failure.kind == GroupsError.Kind.RATE_LIMITED
                || failure.kind == GroupsError.Kind.HTTP && failure.httpStatus >= 500;
    }
    private void publish() { if (!cleared) state.setValue(new State(this)); }
    private static String normalized(String value) { return value.toLowerCase(Locale.ROOT).replace('ё', 'е'); }
    private static void requireMain() {
        if (Looper.myLooper() != Looper.getMainLooper()) throw new IllegalStateException("Groups state must be changed on main");
    }
    @Override protected void onCleared() {
        cleared = true; generation++;
        if (request != null) request.cancel();
        if (snapshots != null) snapshots.close();
        repository.close(); super.onCleared();
    }
}
