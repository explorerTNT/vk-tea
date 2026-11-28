package com.vktea.friends;

import android.content.Context;
import android.os.Looper;
import androidx.annotation.NonNull;
import androidx.lifecycle.LiveData;
import androidx.lifecycle.MutableLiveData;
import androidx.lifecycle.ViewModel;
import androidx.lifecycle.ViewModelProvider;
import com.vktea.auth.Session;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Objects;

/** A paged, in-memory snapshot, invalidated on any account/session change. */
public final class FriendRequestsViewModel extends ViewModel {
    public static final class State {
        public final List<Friend> items;
        public final boolean loading, refreshing, loaded, hasMore, actionInFlight;
        public final FriendsError error;
        public final int total;
        State(FriendRequestsViewModel vm) {
            items = vm.items; loading = vm.loading; loaded = vm.loaded;
            refreshing = loading && vm.refreshing; error = vm.error; total = vm.total; actionInFlight = vm.actionInFlight;
            hasMore = loaded && vm.offset < vm.total;
        }
    }
    public static final class Factory implements ViewModelProvider.Factory {
        private final Context context;
        public Factory(Context context) { this.context = context.getApplicationContext(); }
        @NonNull @Override public <T extends ViewModel> T create(@NonNull Class<T> type) {
            if (!type.isAssignableFrom(FriendRequestsViewModel.class)) throw new IllegalArgumentException("Unsupported ViewModel");
            return type.cast(new FriendRequestsViewModel(context, FriendRequestsRepository.create(context)));
        }
    }
    private final Context context;
    private final FriendRequestsRepository repository;
    private final MutableLiveData<State> state = new MutableLiveData<>();
    private List<Friend> items = Collections.emptyList();
    private boolean loading, refreshing, loaded, cleared, actionInFlight;
    private int total, offset, failedOffset;
    private long requestGeneration, sessionGeneration;
    private String sessionUser;
    private FriendsError error;
    private FriendsRepository.Request request, actionRequest;

    public FriendRequestsViewModel(Context context, FriendRequestsRepository repository) {
        this.context = context.getApplicationContext(); this.repository = repository;
        Session.Snapshot snapshot = Session.snapshot(context);
        sessionGeneration = snapshot.generation; sessionUser = snapshot.userId;
        publish();
    }
    public LiveData<State> state() { return state; }
    public State getCurrentState() { return state.getValue(); }
    public boolean isCurrentSession() {
        Session.Snapshot now = Session.snapshot(context);
        return now.generation == sessionGeneration && Objects.equals(now.userId, sessionUser)
                && now.token != null && !now.token.isEmpty();
    }
    public void sessionChanged() {
        requireMain();
        if (cleared) return;
        Session.Snapshot current = Session.snapshot(context);
        if (sessionGeneration == current.generation && Objects.equals(sessionUser, current.userId)) return;
        ++requestGeneration;
        if (request != null) request.cancel();
        if (actionRequest != null) actionRequest.cancel();
        actionRequest = null; actionInFlight = false;
        request = null; loading = refreshing = loaded = false;
        items = Collections.emptyList(); total = offset = failedOffset = 0; error = null;
        sessionGeneration = current.generation; sessionUser = current.userId;
        publish();
    }
    public void ensureLoaded() { requireMain(); sessionChanged(); if (!loaded && !loading && !actionInFlight && error == null) load(0); }
    public void refresh() { requireMain(); sessionChanged(); if (!loading && !actionInFlight) load(0); }
    public void loadMore() { requireMain(); sessionChanged(); if (loaded && !loading && !actionInFlight && error == null && offset < total) load(offset); }
    public void retry() { requireMain(); sessionChanged(); if (!loading && !actionInFlight && error != null) load(failedOffset); }

    /** The caller must pass the exact row from the currently visible snapshot. */
    public void respond(Friend friend, boolean accept) {
        requireMain();
        if (cleared || loading || actionInFlight || !isCurrentSession() || friend == null || !items.contains(friend)) return;
        final long generation = ++requestGeneration, session = sessionGeneration;
        final String user = sessionUser;
        actionInFlight = true; error = null; publish();
        FriendsRepository.Request started = repository.respond(friend.id, accept, new FriendRequestsRepository.ActionCallback() {
            private boolean currentAction() {
                Session.Snapshot now = Session.snapshot(context);
                return !cleared && actionInFlight && requestGeneration == generation && session == now.generation
                        && Objects.equals(user, now.userId);
            }
            @Override public void success() {
                if (!currentAction()) return;
                actionRequest = null; actionInFlight = false;
                // Re-read the first page: deleting from a paged snapshot shifts server offsets.
                load(0);
            }
            @Override public void error(FriendsError failure) {
                if (!currentAction()) return;
                actionRequest = null; actionInFlight = false;
                error = failure; failedOffset = 0; publish();
            }
        });
        if (actionInFlight && requestGeneration == generation) actionRequest = started;
    }

    private void load(int requestedOffset) {
        if (cleared) return;
        final long generation = ++requestGeneration, session = sessionGeneration;
        final String user = sessionUser;
        loading = true; refreshing = loaded && requestedOffset == 0; error = null; publish();
        FriendsRepository.Request started = repository.load(requestedOffset, new FriendRequestsRepository.Callback() {
            @Override public void success(FriendRequestsRepository.Page page) {
                if (!current(generation, session, user)) return;
                if (page == null || page.items == null || page.consumed < 0 || page.total < 0
                        || page.total > VkFriendRequestsRepository.MAX_TOTAL
                        || (long) requestedOffset + page.consumed > VkFriendRequestsRepository.MAX_TOTAL
                        || page.consumed == 0 && requestedOffset < page.total) {
                    error(new FriendsError(FriendsError.Kind.MALFORMED)); return;
                }
                LinkedHashMap<Long, Friend> merged = new LinkedHashMap<>();
                if (requestedOffset > 0) for (Friend row : items) merged.put(row.id, row);
                for (Friend row : page.items) if (row != null && row.id > 0) merged.putIfAbsent(row.id, row);
                items = Collections.unmodifiableList(new ArrayList<>(merged.values()));
                offset = requestedOffset + page.consumed; total = page.total;
                request = null; loading = refreshing = false; loaded = true; error = null; publish();
            }
            @Override public void error(FriendsError failure) {
                if (!current(generation, session, user)) return;
                request = null; loading = refreshing = false; error = failure; failedOffset = requestedOffset;
                if (failure.kind == FriendsError.Kind.AUTH) { items = Collections.emptyList(); total = offset = 0; loaded = false; }
                publish();
            }
        });
        if (current(generation, session, user)) request = started;
    }
    private boolean current(long generation, long session, String user) {
        Session.Snapshot now = Session.snapshot(context);
        return !cleared && loading && requestGeneration == generation && session == now.generation
                && Objects.equals(user, now.userId);
    }
    private void publish() { if (!cleared) state.setValue(new State(this)); }
    private static void requireMain() {
        if (Looper.myLooper() != Looper.getMainLooper()) throw new IllegalStateException("Requests state must be changed on main");
    }
    @Override protected void onCleared() {
        cleared = true; ++requestGeneration;
        if (request != null) request.cancel();
        if (actionRequest != null) actionRequest.cancel();
        repository.close(); super.onCleared();
    }
}
