package com.vktea.notifications;

import android.content.Context;
import androidx.annotation.NonNull;
import androidx.lifecycle.LiveData;
import androidx.lifecycle.MutableLiveData;
import androidx.lifecycle.ViewModel;
import androidx.lifecycle.ViewModelProvider;
import com.vktea.auth.Session;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.function.BooleanSupplier;
import java.util.function.LongSupplier;

/** Keeps the visible snapshot when refresh or a subsequent page fails. */
public final class NotificationsViewModel extends ViewModel {
    public static final class State {
        public final List<NotificationEvent> items;
        public final boolean loaded, loading, refreshing, loadingMore;
        public final boolean markingViewed;
        public final String nextFrom;
        public final String filters;
        public final NotificationsError error;
        private State(NotificationsViewModel model) {
            items = model.items; loaded = model.loaded; loading = model.loading;
            loadingMore = model.loading && model.pageRequest;
            markingViewed = model.markingViewed;
            refreshing = model.loading && model.loaded && !model.pageRequest;
            nextFrom = model.nextFrom; filters = model.filters; error = model.error;
        }
    }
    public static final class MarkViewedEvent {
        public final long session;
        public final NotificationsError error;
        private boolean consumed;
        MarkViewedEvent(long session, NotificationsError error) { this.session = session; this.error = error; }
        public boolean consume() { if (consumed) return false; consumed = true; return true; }
    }
    public static final class Factory implements ViewModelProvider.Factory {
        private final Context context;
        public Factory(Context context) { this.context = context.getApplicationContext(); }
        @NonNull @Override public <T extends ViewModel> T create(@NonNull Class<T> type) {
            if (!type.isAssignableFrom(NotificationsViewModel.class)) throw new IllegalArgumentException("Unsupported ViewModel");
            return type.cast(new NotificationsViewModel(NotificationsRepository.create(context), Session::generation,
                    () -> { String token = Session.snapshot(context).token; return token != null && !token.isEmpty(); },
                    (android.app.Application) context.getApplicationContext()));
        }
    }
    private final NotificationsRepository repository;
    private final MutableLiveData<State> state = new MutableLiveData<>();
    private final MutableLiveData<MarkViewedEvent> markEvents = new MutableLiveData<>();
    private List<NotificationEvent> items = Collections.emptyList();
    private String nextFrom = "";
    private String filters = "";
    private final android.app.Application application;
    private boolean loaded, loading, pageRequest, failedPage, cleared;
    private NotificationsError error;
    private long generation;
    private final LongSupplier sessionGeneration;
    private final BooleanSupplier canLoad;
    private long currentSessionGeneration;
    private NotificationsRepository.Request request;
    private NotificationsRepository.Request markRequest;
    private long markGeneration;
    private boolean markingViewed;
    private final Runnable sessionChangeListener = this::onSessionChanged;
    private void onSessionChanged() {
        synchronizeSession();
        if (!cleared && state.hasActiveObservers() && canLoad.getAsBoolean()) ensureLoaded();
    }

    public NotificationsViewModel(NotificationsRepository repository) { this(repository, Session::generation, () -> true, null); }
    NotificationsViewModel(NotificationsRepository repository, LongSupplier sessionGeneration, BooleanSupplier canLoad) {
        this(repository, sessionGeneration, canLoad, null);
    }
    NotificationsViewModel(NotificationsRepository repository, LongSupplier sessionGeneration, BooleanSupplier canLoad,
                           android.app.Application application) {
        this.repository = repository;
        this.application = application;
        this.sessionGeneration = sessionGeneration;
        this.canLoad = canLoad;
        this.currentSessionGeneration = sessionGeneration.getAsLong();
        if (application != null) filters = NotificationFilters.read(application);
        Session.addChangeListener(sessionChangeListener);
        publish();
    }
    public LiveData<State> state() { return state; }
    public LiveData<MarkViewedEvent> markEvents() { return markEvents; }
    public State getCurrentState() { return state.getValue(); }
    public void ensureLoaded() { synchronizeSession(); if (!cleared && canLoad.getAsBoolean() && !loaded && !loading && error == null) load(false); }
    public void refresh() { synchronizeSession(); if (!cleared && canLoad.getAsBoolean() && !loading) load(false); }
    public void loadMore() { synchronizeSession(); if (!cleared && canLoad.getAsBoolean() && loaded && !loading && error == null && !nextFrom.isEmpty()) load(true); }
    public void retry() { synchronizeSession(); if (!cleared && canLoad.getAsBoolean() && !loading && error != null) load(failedPage); }

    /** Explicit user action. Uncertain outcomes are not retried or treated as success. */
    public boolean markViewed(long expectedSession) {
        synchronized (Session.class) {
            synchronizeSession();
            if (cleared || markingViewed || expectedSession != currentSessionGeneration || !canLoad.getAsBoolean()) return false;
            final long operation = ++markGeneration;
            markingViewed = true; publish();
            NotificationsRepository.Request started = repository.markViewed(expectedSession, new NotificationsRepository.Callback<Boolean>() {
                @Override public void success(Boolean result) {
                    if (!markCurrent(operation, expectedSession)) return;
                    markRequest = null; markingViewed = false; publish();
                    markEvents.setValue(new MarkViewedEvent(expectedSession,
                            Boolean.TRUE.equals(result) ? null : new NotificationsError(NotificationsError.Kind.MALFORMED)));
                }
                @Override public void error(NotificationsError failure) {
                    if (!markCurrent(operation, expectedSession)) return;
                    markRequest = null; markingViewed = false; publish();
                    markEvents.setValue(new MarkViewedEvent(expectedSession, failure));
                }
            });
            if (markCurrent(operation, expectedSession)) markRequest = started;
            return true;
        }
    }
    private boolean markCurrent(long operation, long expectedSession) {
        if (synchronizeSession()) return false;
        return !cleared && markingViewed && markGeneration == operation
                && currentSessionGeneration == expectedSession && canLoad.getAsBoolean();
    }

    /** A dialog opened under an older session must never alter the new account. */
    public boolean setFilters(String selection, long expectedSession) {
        synchronized (Session.class) {
            synchronizeSession();
            if (cleared || expectedSession != currentSessionGeneration || !canLoad.getAsBoolean()) return false;
            String canonical = NotificationFilters.canonical(selection);
            if (filters.equals(canonical)) return true;
            generation++;
            if (request != null) request.cancel();
            request = null;
            filters = canonical;
            if (application != null) NotificationFilters.write(application, filters);
            items = Collections.emptyList(); nextFrom = "";
            loaded = loading = pageRequest = failedPage = false; error = null;
            publish();
            load(false);
            return true;
        }
    }

    /** Clear the previous account before displaying or paging its retained snapshot. */
    public boolean synchronizeSession() {
        if (cleared) return false;
        long current = sessionGeneration.getAsLong();
        if (current == currentSessionGeneration) return false;
        currentSessionGeneration = current;
        filters = application == null ? "" : NotificationFilters.read(application);
        generation++;
        markGeneration++;
        if (markRequest != null) markRequest.cancel();
        markRequest = null; markingViewed = false;
        markEvents.setValue(null);
        NotificationsRepository.Request previous = request;
        request = null;
        if (previous != null) previous.cancel();
        items = Collections.emptyList();
        nextFrom = "";
        loaded = loading = pageRequest = failedPage = false;
        error = null;
        publish();
        return true;
    }

    private void load(boolean next) {
        synchronized (Session.class) {
        if (synchronizeSession() || !canLoad.getAsBoolean()) return;
        final String cursor = next ? nextFrom : "";
        final long current = ++generation;
        pageRequest = next; loading = true; error = null; publish();
        NotificationsRepository.Request started = repository.load(cursor, filters, new NotificationsRepository.Callback<EventPage>() {
            @Override public void success(EventPage page) {
                if (!isCurrent(current)) return;
                request = null; loading = false; loaded = true;
                List<NotificationEvent> result = new ArrayList<>();
                if (next) result.addAll(items);
                if (page.items != null) for (NotificationEvent item : page.items) if (item != null) result.add(item);
                items = Collections.unmodifiableList(result);
                String newCursor = page.nextFrom == null ? "" : page.nextFrom;
                nextFrom = next && cursor.equals(newCursor) ? "" : newCursor;
                publish();
            }
            @Override public void error(NotificationsError failure) {
                if (!isCurrent(current)) return;
                request = null; loading = false; error = failure; failedPage = next;
                if (failure.kind == NotificationsError.Kind.AUTH) {
                    items = Collections.emptyList(); loaded = false; nextFrom = ""; failedPage = false;
                }
                publish();
            }
        });
        if (isCurrent(current)) request = started;
        }
    }
    private boolean isCurrent(long value) {
        if (synchronizeSession()) return false;
        return !cleared && loading && generation == value;
    }
    private void publish() { if (!cleared) state.setValue(new State(this)); }
    @Override protected void onCleared() {
        cleared = true; generation++;
        Session.removeChangeListener(sessionChangeListener);
        if (request != null) request.cancel();
        if (markRequest != null) markRequest.cancel();
        repository.close(); super.onCleared();
    }
}
