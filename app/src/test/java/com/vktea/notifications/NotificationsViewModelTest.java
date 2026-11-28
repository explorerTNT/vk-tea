package com.vktea.notifications;

import static org.junit.Assert.*;

import androidx.lifecycle.ViewModel;
import androidx.lifecycle.ViewModelProvider;
import androidx.lifecycle.ViewModelStore;
import org.junit.After;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;
import org.robolectric.annotation.LooperMode;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.concurrent.atomic.AtomicLong;

@RunWith(RobolectricTestRunner.class)
@Config(sdk = 28)
@LooperMode(LooperMode.Mode.PAUSED)
public class NotificationsViewModelTest {
    private final FakeRepository repository = new FakeRepository();
    private final ViewModelStore store = new ViewModelStore();
    private final NotificationsViewModel model = new ViewModelProvider(store, new ViewModelProvider.Factory() {
        @Override public <T extends ViewModel> T create(Class<T> type) {
            return type.cast(new NotificationsViewModel(repository));
        }
    }).get(NotificationsViewModel.class);

    @After public void close() { store.clear(); }

    @Test public void sessionChangeClearsOldPageCancelsRequestAndNeverMixesAccounts() {
        AtomicLong account = new AtomicLong(1);
        FakeRepository isolated = new FakeRepository();
        NotificationsViewModel subject = new NotificationsViewModel(isolated, account::get, () -> true);
        try {
            subject.ensureLoaded();
            isolated.requests.get(0).success(page("account A", "cursor-A"));
            subject.loadMore();
            Pending oldPage = isolated.requests.get(1);
            assertEquals("cursor-A", oldPage.cursor);

            account.set(2);
            assertTrue(subject.synchronizeSession());
            assertTrue(oldPage.canceled);
            assertTrue(subject.getCurrentState().items.isEmpty());
            assertEquals("", subject.getCurrentState().nextFrom);
            assertFalse(subject.getCurrentState().loading);

            subject.ensureLoaded();
            assertEquals("", isolated.requests.get(2).cursor);
            oldPage.success(page("late account A", "cursor-A2"));
            assertTrue(subject.getCurrentState().items.isEmpty());
            assertTrue(subject.getCurrentState().loading);
            isolated.requests.get(2).success(page("account B", "cursor-B"));
            assertEquals(1, subject.getCurrentState().items.size());
            assertEquals("account B", subject.getCurrentState().items.get(0).text);
            assertEquals("cursor-B", subject.getCurrentState().nextFrom);
        } finally { subject.onCleared(); }
    }

    @Test public void staleCallbackDetectsNewSessionBeforeListenerDelivery() {
        AtomicLong account = new AtomicLong(1);
        FakeRepository isolated = new FakeRepository();
        NotificationsViewModel subject = new NotificationsViewModel(isolated, account::get, () -> true);
        try {
            subject.ensureLoaded();
            Pending old = isolated.requests.get(0);
            account.set(2);
            old.success(page("late account A", "cursor-A"));
            assertTrue(old.canceled);
            assertTrue(subject.getCurrentState().items.isEmpty());
            assertFalse(subject.getCurrentState().loading);
            assertEquals("", subject.getCurrentState().nextFrom);
            subject.ensureLoaded();
            assertEquals("", isolated.requests.get(1).cursor);
        } finally { subject.onCleared(); }
    }

    @Test public void pagingFailureRetainsItemsAndRetryUsesSameCursor() {
        model.ensureLoaded(); model.ensureLoaded();
        assertEquals(1, repository.requests.size());
        assertEquals("", repository.requests.get(0).cursor);
        repository.requests.get(0).success(page("first", "cursor-1"));
        model.loadMore(); model.loadMore();
        assertEquals(2, repository.requests.size());
        assertEquals("cursor-1", repository.requests.get(1).cursor);
        assertTrue(state().loadingMore);
        repository.requests.get(1).error(NotificationsError.Kind.NETWORK);
        assertEquals("first", state().items.get(0).text);
        assertFalse(state().loading);
        model.ensureLoaded(); model.loadMore();
        assertEquals(2, repository.requests.size());
        model.retry(); assertEquals("cursor-1", repository.requests.get(2).cursor);
        repository.requests.get(2).success(page("second", "cursor-1"));
        assertEquals(2, state().items.size());
        assertEquals("first", state().items.get(0).text);
        assertEquals("second", state().items.get(1).text);
        assertEquals("", state().nextFrom); // A repeated cursor cannot create an infinite paging loop.
        model.loadMore(); assertEquals(3, repository.requests.size());
        try { state().items.clear(); fail("Published rows must be immutable"); }
        catch (UnsupportedOperationException expected) { }
    }

    @Test public void failedRefreshRetainsRowsButAuthenticationFailureClearsThem() {
        model.ensureLoaded(); repository.requests.get(0).success(page("old account", "next"));
        model.refresh(); assertTrue(state().refreshing);
        repository.requests.get(1).error(NotificationsError.Kind.NETWORK);
        assertEquals("old account", state().items.get(0).text);
        model.retry(); assertEquals("", repository.requests.get(2).cursor);
        repository.requests.get(2).error(NotificationsError.Kind.AUTH);
        assertFalse(state().loaded); assertTrue(state().items.isEmpty());
        assertEquals("", state().nextFrom);
        model.ensureLoaded(); assertEquals(3, repository.requests.size());
        model.retry(); repository.requests.get(3).success(page("new account", ""));
        assertEquals("new account", state().items.get(0).text);
    }

    @Test public void staleCallbacksCannotReplaceNewerStateAndClearCancelsRequest() {
        model.ensureLoaded(); Pending old = repository.requests.get(0);
        old.success(page("first", ""));
        model.refresh(); Pending current = repository.requests.get(1);
        old.success(page("stale", "")); old.error(NotificationsError.Kind.AUTH);
        assertTrue(state().loading); assertEquals("first", state().items.get(0).text);
        store.clear(); assertTrue(current.canceled); assertTrue(repository.closed);
        current.success(page("late", ""));
        assertEquals("first", state().items.get(0).text);
    }

    @Test public void changingFilterCancelsOldPageAndRestartsAtFirstCursor() {
        model.ensureLoaded();
        repository.requests.get(0).success(page("first", "cursor"));
        model.loadMore();
        Pending stale = repository.requests.get(1);
        assertTrue(model.setFilters("likes,comments", com.vktea.auth.Session.generation()));
        assertTrue(stale.canceled);
        assertTrue(state().items.isEmpty());
        assertEquals("", repository.requests.get(2).cursor);
        assertEquals("comments,likes", repository.requests.get(2).filters);
        stale.success(page("old", "old-cursor"));
        assertTrue(state().items.isEmpty());
        repository.requests.get(2).success(page("filtered", "filtered-next"));
        model.loadMore();
        assertEquals("filtered-next", repository.requests.get(3).cursor);
        assertEquals("comments,likes", repository.requests.get(3).filters);
    }

    @Test public void staleFilterDialogCannotChangeCurrentSession() {
        AtomicLong epoch = new AtomicLong(1);
        FakeRepository isolated = new FakeRepository();
        NotificationsViewModel subject = new NotificationsViewModel(isolated, epoch::get, () -> true);
        try {
            subject.ensureLoaded();
            epoch.set(2);
            assertFalse(subject.setFilters("likes", 1));
            assertEquals("", subject.getCurrentState().filters);
            assertEquals(1, isolated.requests.size());
        } finally { subject.onCleared(); }
    }

    private NotificationsViewModel.State state() { return model.getCurrentState(); }
    private static EventPage page(String text, String cursor) {
        NotificationEvent event = new NotificationEvent("comment_post", 1, "Author", "", text, "", "");
        return new EventPage(Collections.singletonList(event), cursor, 0);
    }
    private static final class Pending implements NotificationsRepository.Request {
        final String cursor, filters; final NotificationsRepository.Callback<EventPage> callback; boolean canceled;
        Pending(String cursor, String filters, NotificationsRepository.Callback<EventPage> callback) { this.cursor = cursor; this.filters = filters; this.callback = callback; }
        void success(EventPage page) { callback.success(page); }
        void error(NotificationsError.Kind kind) { callback.error(new NotificationsError(kind)); }
        @Override public void cancel() { canceled = true; }
    }
    private static final class FakeRepository implements NotificationsRepository {
        final List<Pending> requests = new ArrayList<>(); boolean closed;
        @Override public Request load(String cursor, Callback<EventPage> callback) {
            return load(cursor, "", callback);
        }
        @Override public Request load(String cursor, String filters, Callback<EventPage> callback) {
            Pending pending = new Pending(cursor, filters, callback); requests.add(pending); return pending;
        }
        @Override public void close() { closed = true; }
    }
}
