package com.vktea.friends;

import static org.junit.Assert.*;
import android.content.Context;
import com.vktea.auth.Session;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.annotation.Config;

@RunWith(RobolectricTestRunner.class)
@Config(sdk = 28)
public class FriendRequestsViewModelTest {
    private Context context;
    private FakeRepository repository;
    private FriendRequestsViewModel model;
    @Before public void setup() {
        context = RuntimeEnvironment.getApplication();
        context.getSharedPreferences("session", Context.MODE_PRIVATE).edit().clear().commit();
        Session.save(context, "synthetic-token", "101");
        repository = new FakeRepository(); model = new FriendRequestsViewModel(context, repository);
    }
    @After public void cleanup() {
        model.onCleared();
        context.getSharedPreferences("session", Context.MODE_PRIVATE).edit().clear().commit();
    }
    private static Friend friend(long id) { return new Friend(id, "Synthetic", "", "", false, false, 0, 0, ""); }
    @Test public void pagesUseRawOffsetsDeduplicateAndRetryWithoutLosingItems() {
        model.ensureLoaded(); model.ensureLoaded();
        assertEquals(Arrays.asList(0), repository.offsets);
        repository.callbacks.get(0).success(new FriendRequestsRepository.Page(Arrays.asList(friend(1), friend(2)), 5, 3));
        assertEquals(2, model.getCurrentState().items.size()); assertTrue(model.getCurrentState().hasMore);
        model.loadMore(); model.loadMore(); assertEquals(Arrays.asList(0, 3), repository.offsets);
        repository.callbacks.get(1).error(new FriendsError(FriendsError.Kind.NETWORK));
        assertEquals(2, model.getCurrentState().items.size());
        model.retry(); assertEquals(Arrays.asList(0, 3, 3), repository.offsets);
        repository.callbacks.get(2).success(new FriendRequestsRepository.Page(Arrays.asList(friend(2), friend(3)), 5, 2));
        assertEquals(3, model.getCurrentState().items.size()); assertFalse(model.getCurrentState().hasMore);
    }
    @Test public void refreshFailureKeepsRowsAndAccountSwitchRejectsLateResponse() {
        model.ensureLoaded();
        repository.callbacks.get(0).success(new FriendRequestsRepository.Page(Collections.singletonList(friend(1)), 1, 1));
        model.refresh(); repository.callbacks.get(1).error(new FriendsError(FriendsError.Kind.NETWORK));
        assertEquals(1, model.getCurrentState().items.size());
        model.retry();
        Session.save(context, "another-synthetic-token", "202"); model.sessionChanged();
        assertTrue(repository.requests.get(2).cancelled); assertTrue(model.getCurrentState().items.isEmpty());
        repository.callbacks.get(2).success(new FriendRequestsRepository.Page(Collections.singletonList(friend(2)), 1, 1));
        assertTrue(model.getCurrentState().items.isEmpty());
        model.ensureLoaded(); assertEquals(4, repository.offsets.size());
    }
    @Test public void responseDisablesConcurrentActionsAndRefreshesAfterSuccess() {
        model.ensureLoaded();
        Friend row = friend(1);
        repository.callbacks.get(0).success(new FriendRequestsRepository.Page(Collections.singletonList(row), 1, 1));
        model.respond(row, true); model.respond(row, false); model.refresh();
        assertTrue(model.getCurrentState().actionInFlight);
        assertEquals(1, repository.actions.size());
        assertEquals(1, repository.offsets.size());
        repository.actions.get(0).success();
        assertFalse(model.getCurrentState().actionInFlight);
        assertEquals(Arrays.asList(0, 0), repository.offsets);
        repository.callbacks.get(1).success(new FriendRequestsRepository.Page(Collections.emptyList(), 0, 0));
        assertTrue(model.getCurrentState().items.isEmpty());
    }
    @Test public void lateMutationCallbackCannotChangeAnotherSession() {
        model.ensureLoaded();
        Friend row = friend(1);
        repository.callbacks.get(0).success(new FriendRequestsRepository.Page(Collections.singletonList(row), 1, 1));
        model.respond(row, false);
        Session.save(context, "another-synthetic-token", "202"); model.sessionChanged();
        repository.actions.get(0).success();
        assertTrue(model.getCurrentState().items.isEmpty());
        assertEquals(1, repository.offsets.size());
    }
    @Test public void failedResponseKeepsRowsAndDoesNotRetryMutation() {
        model.ensureLoaded();
        Friend row = friend(1);
        repository.callbacks.get(0).success(new FriendRequestsRepository.Page(Collections.singletonList(row), 1, 1));
        model.respond(row, true);
        repository.actions.get(0).error(new FriendsError(FriendsError.Kind.NETWORK));
        assertEquals(1, model.getCurrentState().items.size());
        assertNotNull(model.getCurrentState().error);
        model.retry();
        assertEquals(1, repository.actions.size());
        assertEquals(Arrays.asList(0, 0), repository.offsets);
    }
    private static final class FakeRepository implements FriendRequestsRepository {
        final List<Integer> offsets = new ArrayList<>();
        final List<ActionCallback> actions = new ArrayList<>();
        final List<Callback> callbacks = new ArrayList<>();
        final List<FakeRequest> requests = new ArrayList<>();
        @Override public FriendsRepository.Request load(int offset, Callback callback) {
            offsets.add(offset); callbacks.add(callback); FakeRequest result = new FakeRequest(); requests.add(result); return result;
        }
        @Override public FriendsRepository.Request respond(long userId, boolean accept, ActionCallback callback) { actions.add(callback); return () -> { }; }
        @Override public void close() { }
    }
    private static final class FakeRequest implements FriendsRepository.Request {
        boolean cancelled;
        @Override public void cancel() { cancelled = true; }
    }
}
