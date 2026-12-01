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
    /** Distinct from VK's non-negative list IDs, including list ID zero. */
    public static final long ALL_LISTS = -1L;
    public static final class State {
        public final List<Friend> items, visibleItems;
        public final String query;
        public final boolean onlineOnly, loading, refreshing, loaded;
        public final boolean fromCache;
        public final long cacheTime;
        public final FriendsError error;
        public final int totalCount, onlineCount;
        public final long selectedListId;
        public final List<FriendList> lists;
        public final boolean listsLoading, listsLoaded;
        public final FriendsError listsError;
        private State(FriendsViewModel model) {
            selectedListId = model.selectedListId;
            boolean folder = selectedListId != ALL_LISTS;
            items = folder ? model.listItems : model.items;
            query = model.query; onlineOnly = model.onlineOnly;
            loading = folder ? model.listLoading : model.loading;
            loaded = folder ? model.listLoaded : model.loaded;
            refreshing = loading && loaded; error = folder ? model.listError : model.error;
            fromCache = !folder && model.fromCache; cacheTime = fromCache ? model.cacheTime : 0;
            lists = model.lists; listsLoading = model.listsLoading; listsLoaded = model.listsLoaded; listsError = model.listsError;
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
    private long selectedListId = ALL_LISTS, listGeneration, listsGeneration;
    private List<Friend> listItems = Collections.emptyList();
    private List<FriendList> lists = Collections.emptyList();
    private boolean listLoading, listLoaded, listsLoading, listsLoaded;
    private FriendsError listError, listsError;
    private FriendsRepository.Request listRequest, listsRequest;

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
        if (listRequest != null) listRequest.cancel();
        if (listsRequest != null) listsRequest.cancel();
        request = null; loading = loaded = fromCache = liveAccepted = false;
        items = Collections.emptyList(); error = null; cacheTime = 0; onlineOnly = false; query = "";
        listGeneration++; listsGeneration++; selectedListId = ALL_LISTS;
        listRequest = listsRequest = null;
        listItems = Collections.emptyList(); lists = Collections.emptyList();
        listLoading = listLoaded = listsLoading = listsLoaded = false;
        listError = listsError = null;
        sessionGeneration = now.generation; sessionUser = now.userId;
        publish();
    }
    public void ensureLoaded() {
        requireMain(); sessionChanged();
        if (selectedListId != ALL_LISTS) { if (!listLoaded && !listLoading && listError == null) loadSelected(); }
        else if (!loaded && !loading && error == null) load();
    }
    public void refresh() {
        requireMain(); sessionChanged();
        if (selectedListId != ALL_LISTS) { if (!listLoading) loadSelected(); }
        else if (!loading) load();
    }
    public void retry() {
        requireMain(); sessionChanged();
        if (selectedListId != ALL_LISTS) { if (!listLoading && listError != null) loadSelected(); }
        else if (!loading && error != null) load();
    }

    /** ALL_LISTS selects the complete directory. Existing query and online filter remain active. */
    public void selectList(long id) {
        requireMain(); sessionChanged();
        if (cleared || id < ALL_LISTS || id == selectedListId) return;
        // A selected folder owns the foreground read: stop any in-flight full-directory load.
        // A previously completed full snapshot (including its offline state) stays intact.
        if (id != ALL_LISTS && loading) {
            generation++;
            if (request != null) request.cancel();
            request = null; loading = false;
        }
        listGeneration++;
        if (listRequest != null) listRequest.cancel();
        listRequest = null; listLoading = listLoaded = false; listError = null;
        listItems = Collections.emptyList(); selectedListId = id;
        if (id == ALL_LISTS && fromCache) onlineOnly = false;
        publish();
        ensureLoaded();
    }

    /** Fetch list names only when the user opens the list selector. */
    public void ensureListsLoaded() {
        requireMain(); sessionChanged();
        if (!cleared && !listsLoaded && !listsLoading && listsError == null) loadLists();
    }
    public void refreshLists() { requireMain(); sessionChanged(); if (!cleared && !listsLoading) loadLists(); }
    public void retryLists() { requireMain(); sessionChanged(); if (!cleared && !listsLoading && listsError != null) loadLists(); }
    /** Closing the selector cancels its pending read without discarding a complete catalog. */
    public void cancelLists() {
        requireMain();
        if (cleared || !listsLoading) return;
        listsGeneration++;
        if (listsRequest != null) listsRequest.cancel();
        listsRequest = null;
        listsLoading = false;
        listsError = null;
        publish();
    }
    public void setQuery(String value) {
        requireMain(); if (cleared) return;
        String next = value == null ? "" : value;
        if (!next.equals(query)) { query = next; publish(); }
    }
    public void setOnlineOnly(boolean value) {
        requireMain();
        if (selectedListId == ALL_LISTS && fromCache && value) { publish(); return; }
        if (!cleared && onlineOnly != value) { onlineOnly = value; publish(); }
    }

    private void loadSelected() {
        if (cleared || selectedListId == ALL_LISTS) return;
        final long id = selectedListId, requested = ++listGeneration;
        final long sourceSession = sessionGeneration;
        final String sourceUser = sessionUser;
        final boolean sourceAuthorized = isCurrentSession();
        listLoading = true; listError = null; publish();
        if (!currentList(id, requested) || !currentSession(sourceSession, sourceUser, sourceAuthorized)) return;
        FriendsRepository.Request started = repository.loadList(id, new FriendsRepository.Callback<List<Friend>>() {
            @Override public void success(List<Friend> result) {
                if (!currentList(id, requested) || !currentSession(sourceSession, sourceUser, sourceAuthorized)) return;
                listRequest = null; listLoading = false; listLoaded = true;
                LinkedHashMap<Long, Friend> unique = new LinkedHashMap<>();
                if (result != null) for (Friend row : result) if (row != null && row.id > 0) unique.putIfAbsent(row.id, row);
                listItems = Collections.unmodifiableList(new ArrayList<>(unique.values()));
                publish();
            }
            @Override public void error(FriendsError failure) {
                if (!currentList(id, requested) || !currentSession(sourceSession, sourceUser, sourceAuthorized)) return;
                if (failure.kind == FriendsError.Kind.AUTH) {
                    invalidateAuthentication(failure, sourceUser, sourceSession);
                    return;
                }
                listRequest = null; listLoading = false; listError = failure;
                if (failure.kind == FriendsError.Kind.ACCESS) {
                    listItems = Collections.emptyList(); listLoaded = false;
                }
                publish();
            }
        });
        if (currentList(id, requested)) listRequest = started;
    }

    private boolean currentList(long id, long requested) {
        return !cleared && selectedListId == id && listLoading && listGeneration == requested;
    }

    private void loadLists() {
        if (cleared) return;
        final long requested = ++listsGeneration, sourceSession = sessionGeneration;
        final String sourceUser = sessionUser;
        final boolean sourceAuthorized = isCurrentSession();
        listsLoading = true; listsError = null; publish();
        if (!currentLists(requested) || !currentSession(sourceSession, sourceUser, sourceAuthorized)) return;
        FriendsRepository.Request started = repository.loadLists(new FriendsRepository.Callback<List<FriendList>>() {
            @Override public void success(List<FriendList> result) {
                if (!currentLists(requested) || !currentSession(sourceSession, sourceUser, sourceAuthorized)) return;
                listsRequest = null; listsLoading = false; listsLoaded = true;
                LinkedHashMap<Long, FriendList> unique = new LinkedHashMap<>();
                if (result != null) for (FriendList row : result)
                    if (row != null && row.id >= 0 && row.name != null && !row.name.trim().isEmpty()) unique.putIfAbsent(row.id, row);
                lists = Collections.unmodifiableList(new ArrayList<>(unique.values()));
                publish();
            }
            @Override public void error(FriendsError failure) {
                if (!currentLists(requested) || !currentSession(sourceSession, sourceUser, sourceAuthorized)) return;
                if (failure.kind == FriendsError.Kind.AUTH) {
                    invalidateAuthentication(failure, sourceUser, sourceSession);
                    return;
                }
                listsRequest = null; listsLoading = false; listsError = failure;
                if (failure.kind == FriendsError.Kind.ACCESS) {
                    lists = Collections.emptyList(); listsLoaded = false;
                }
                publish();
            }
        });
        if (currentLists(requested)) listsRequest = started;
    }

    private boolean currentLists(long requested) { return !cleared && listsLoading && listsGeneration == requested; }

    /** Authentication failure invalidates all account-derived views and their in-flight reads. */
    private void invalidateAuthentication(FriendsError failure, String user, long sourceSession) {
        generation++; listGeneration++; listsGeneration++;
        if (request != null) request.cancel();
        if (listRequest != null) listRequest.cancel();
        if (listsRequest != null) listsRequest.cancel();
        request = listRequest = listsRequest = null;
        loading = loaded = fromCache = liveAccepted = false;
        listLoading = listLoaded = listsLoading = listsLoaded = false;
        items = Collections.emptyList(); listItems = Collections.emptyList(); lists = Collections.emptyList();
        cacheTime = 0;
        error = listError = listsError = failure;
        if (snapshots != null) snapshots.invalidate(user, sourceSession);
        publish();
    }

    private void load() {
        if (cleared) return;
        long requested = ++generation;
        long sourceSession = sessionGeneration;
        String sourceUser = sessionUser;
        boolean sourceAuthorized = isCurrentSession();
        loading = true; error = null; publish();
        if (!current(requested) || !currentSession(sourceSession, sourceUser, sourceAuthorized)) return;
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
                if (failure.kind == FriendsError.Kind.AUTH) {
                    invalidateAuthentication(failure, sourceUser, sourceSession);
                    return;
                }
                request = null; loading = false; error = failure;
                if (failure.kind == FriendsError.Kind.ACCESS) {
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
        cleared = true; generation++; listGeneration++; listsGeneration++;
        if (request != null) request.cancel();
        if (listRequest != null) listRequest.cancel();
        if (listsRequest != null) listsRequest.cancel();
        if (snapshots != null) snapshots.close();
        repository.close(); super.onCleared();
    }
}
