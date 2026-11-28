package com.vktea.menu;

import static org.junit.Assert.*;
import android.content.Context;
import com.vktea.auth.Session;
import com.vktea.friends.Friend;
import com.vktea.friends.FriendsError;
import com.vktea.friends.FriendsRepository;
import java.util.ArrayList;
import java.util.Calendar;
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
public class BirthdayControllerTest {
    private Context context;
    private FakeRepository repository;
    private BirthdayController controller;
    private Calendar now;
    private BirthdayDates.Result visible;
    private boolean failed;

    @Before public void setup() {
        context = RuntimeEnvironment.getApplication();
        Session.save(context, "synthetic-token", "101");
        now = BirthdayDatesTest.date(2026, 1, 1);
        repository = new FakeRepository();
        controller = new BirthdayController(context, repository, () -> (Calendar) now.clone(),
                (result, error) -> { visible = result; failed = error; });
    }
    @After public void close() {
        controller.close();
        context.getSharedPreferences("session", Context.MODE_PRIVATE).edit().clear().commit();
    }

    private static Friend synthetic(long id, String date) {
        return new Friend(id, "Synthetic", "", "", false, false, 0, 0, "", date);
    }

    @Test public void loadingIsLazyDeduplicatedAndRefreshesOnlyOnNextLocalDay() {
        assertEquals(0, repository.callbacks.size());
        controller.opened(); controller.opened();
        assertEquals(1, repository.callbacks.size());
        repository.callbacks.get(0).success(Collections.singletonList(synthetic(42, "1.1")));
        assertEquals(42, visible.friends.get(0).id);
        controller.opened();
        assertEquals(1, repository.callbacks.size());
        now.add(Calendar.DAY_OF_MONTH, 1);
        controller.opened(); controller.opened();
        assertEquals(2, repository.callbacks.size());
        assertTrue(visible.friends.isEmpty());
    }

    @Test public void errorDoesNotLoopAndRetryIsExplicit() {
        controller.opened();
        repository.callbacks.get(0).error(new FriendsError(FriendsError.Kind.ACCESS));
        assertTrue(failed);
        controller.opened();
        assertEquals(1, repository.callbacks.size());
        controller.retry(); controller.retry();
        assertEquals(2, repository.callbacks.size());
        repository.callbacks.get(1).success(Collections.emptyList());
        assertFalse(failed);
    }

    @Test public void accountChangeClearsAndRejectsLateResponses() {
        controller.opened();
        Session.save(context, "synthetic-other-token", "102");
        controller.sessionChanged();
        assertTrue(repository.requests.get(0).cancelled);
        repository.callbacks.get(0).success(Collections.singletonList(synthetic(42, "1.1")));
        assertTrue(visible.friends.isEmpty());
        controller.opened();
        assertEquals(2, repository.callbacks.size());
        repository.callbacks.get(1).success(Collections.singletonList(synthetic(43, "1.1")));
        assertEquals(43, visible.friends.get(0).id);
    }

    @Test public void friendPreviewUsesSameRequestAndNeverAcceptsOldSession() {
        controller.close();
        List<List<Friend>> snapshots = new ArrayList<>();
        List<Boolean> pending = new ArrayList<>();
        controller = new BirthdayController(context, repository, () -> (Calendar) now.clone(),
                new BirthdayController.View() {
                    @Override public void render(BirthdayDates.Result result, boolean error) { }
                    @Override public void renderFriends(List<Friend> friends, boolean loading, boolean error) {
                        snapshots.add(new ArrayList<>(friends)); pending.add(loading);
                    }
                });
        controller.opened(); controller.opened();
        assertEquals(1, repository.callbacks.size());
        assertTrue(pending.get(pending.size() - 1));
        repository.callbacks.get(0).success(Collections.singletonList(synthetic(42, "1.1")));
        assertEquals(42, snapshots.get(snapshots.size() - 1).get(0).id);
        controller.retry(); controller.retry();
        assertEquals(2, repository.callbacks.size());
        Session.save(context, "synthetic-other-token", "102");
        controller.sessionChanged();
        assertTrue(repository.requests.get(1).cancelled);
        repository.callbacks.get(1).success(Collections.singletonList(synthetic(99, "1.1")));
        assertTrue(snapshots.get(snapshots.size() - 1).isEmpty());
    }

    private static final class FakeRepository implements FriendsRepository {
        final List<Callback<List<Friend>>> callbacks = new ArrayList<>();
        final List<FakeRequest> requests = new ArrayList<>();
        @Override public Request load(Callback<List<Friend>> callback) {
            callbacks.add(callback);
            FakeRequest request = new FakeRequest();
            requests.add(request);
            return request;
        }
        @Override public void close() { }
    }
    private static final class FakeRequest implements FriendsRepository.Request {
        boolean cancelled;
        @Override public void cancel() { cancelled = true; }
    }
}
