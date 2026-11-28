package com.vktea.notifications;

import static org.junit.Assert.*;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.atomic.AtomicLong;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;
import org.robolectric.annotation.LooperMode;

@RunWith(RobolectricTestRunner.class)
@Config(sdk = 28)
@LooperMode(LooperMode.Mode.PAUSED)
public class NotificationsMarkViewedTest {
    @Test public void onlyExplicitMarkRunsOnceAndSuccessEventIsOneShot() {
        AtomicLong epoch = new AtomicLong(1);
        FakeRepository repository = new FakeRepository();
        NotificationsViewModel model = new NotificationsViewModel(repository, epoch::get, () -> true);
        try {
            assertTrue(repository.operations.isEmpty());
            assertTrue(model.markViewed(1)); assertFalse(model.markViewed(1));
            assertTrue(model.getCurrentState().markingViewed); assertEquals(1, repository.operations.size());
            repository.operations.get(0).callback.success(true);
            assertFalse(model.getCurrentState().markingViewed);
            NotificationsViewModel.MarkViewedEvent event = model.markEvents().getValue();
            assertNotNull(event); assertNull(event.error); assertTrue(event.consume()); assertFalse(event.consume());
        } finally { model.onCleared(); }
    }
    @Test public void unknownOutcomeDoesNotBecomeSuccessAndSessionSwitchCancelsLateResponse() {
        AtomicLong epoch = new AtomicLong(1);
        FakeRepository repository = new FakeRepository();
        NotificationsViewModel model = new NotificationsViewModel(repository, epoch::get, () -> true);
        try {
            assertTrue(model.markViewed(1));
            repository.operations.get(0).callback.error(new NotificationsError(NotificationsError.Kind.NETWORK));
            assertNotNull(model.markEvents().getValue().error);
            assertEquals(1, repository.operations.size());
            assertTrue(model.markViewed(1));
            epoch.set(2); model.synchronizeSession();
            assertTrue(repository.operations.get(1).cancelled);
            repository.operations.get(1).callback.success(true);
            assertNull(model.markEvents().getValue());
            assertFalse(model.getCurrentState().markingViewed);
            assertFalse(model.markViewed(1));
        } finally { model.onCleared(); }
    }
    private static final class FakeRepository implements NotificationsRepository {
        final List<Pending> operations = new ArrayList<>();
        @Override public Request load(String from, Callback<EventPage> callback) { return () -> { }; }
        @Override public Request markViewed(long session, Callback<Boolean> callback) {
            Pending pending = new Pending(callback); operations.add(pending); return pending;
        }
        @Override public void close() { }
    }
    private static final class Pending implements NotificationsRepository.Request {
        final NotificationsRepository.Callback<Boolean> callback;
        boolean cancelled;
        Pending(NotificationsRepository.Callback<Boolean> callback) { this.callback = callback; }
        @Override public void cancel() { cancelled = true; }
    }
}
