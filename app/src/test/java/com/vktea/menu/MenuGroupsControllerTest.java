package com.vktea.menu;

import static org.junit.Assert.*;
import android.content.Context;
import com.vktea.auth.Session;
import com.vktea.groups.Group;
import com.vktea.groups.GroupsError;
import com.vktea.groups.GroupsRepository;
import java.util.ArrayList;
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
public class MenuGroupsControllerTest {
    private Context context;
    private FakeRepository repository;
    private MenuGroupsController controller;
    private boolean expanded, loading, failed;
    private List<Group> visible;

    @Before public void setup() {
        context = RuntimeEnvironment.getApplication();
        Session.save(context, "synthetic-token", "101");
        repository = new FakeRepository();
        controller = new MenuGroupsController(context, repository, (e, l, f, groups) -> {
            expanded = e; loading = l; failed = f; visible = groups;
        });
    }
    @After public void close() {
        controller.close();
        context.getSharedPreferences("session", Context.MODE_PRIVATE).edit().clear().commit();
    }
    private static Group group(long id) {
        return new Group(id, "Group " + id, "", "", "", "", 0, false, 0, 0, false);
    }

    @Test public void lazyAndNoDuplicateWhilePendingResultsAreBoundedAndReusable() {
        assertTrue(repository.callbacks.isEmpty());
        controller.toggle();
        assertTrue(expanded); assertTrue(loading);
        controller.toggle(); controller.toggle(); controller.refresh();
        assertEquals(1, repository.callbacks.size());
        List<Group> result = new ArrayList<>();
        for (int i = 1; i <= 8; i++) result.add(group(i));
        repository.callbacks.get(0).success(result);
        result.clear();
        assertFalse(loading); assertEquals(5, visible.size()); assertEquals(1, visible.get(0).id);
        controller.toggle(); controller.toggle();
        assertEquals(1, repository.callbacks.size());
        controller.refresh();
        assertEquals(2, repository.callbacks.size());
    }

    @Test public void failuresDoNotRetryUntilExplicitAction() {
        controller.toggle();
        repository.callbacks.get(0).error(new GroupsError(GroupsError.Kind.ACCESS));
        assertTrue(failed); assertFalse(loading); assertTrue(visible.isEmpty());
        controller.toggle(); controller.toggle();
        assertEquals(1, repository.callbacks.size());
        controller.refresh(); controller.refresh();
        assertEquals(2, repository.callbacks.size());
        repository.callbacks.get(1).success(Collections.emptyList());
        assertFalse(failed); assertTrue(visible.isEmpty());
    }

    @Test public void changedAccountCancelsClearsAndRejectsStaleResponse() {
        controller.toggle();
        Session.save(context, "synthetic-other-token", "102");
        controller.sessionChanged();
        assertTrue(repository.requests.get(0).cancelled);
        assertFalse(expanded); assertTrue(visible.isEmpty());
        repository.callbacks.get(0).success(Collections.singletonList(group(1)));
        assertTrue(visible.isEmpty());
        controller.toggle();
        repository.callbacks.get(1).success(Collections.singletonList(group(2)));
        assertEquals(2, visible.get(0).id);
    }

    @Test public void closeCancelsPendingAndRejectsCallback() {
        controller.toggle();
        controller.close();
        assertTrue(repository.requests.get(0).cancelled);
        repository.callbacks.get(0).success(Collections.singletonList(group(1)));
        assertTrue(visible.isEmpty());
    }

    private static final class FakeRepository implements GroupsRepository {
        final List<Callback<List<Group>>> callbacks = new ArrayList<>();
        final List<FakeRequest> requests = new ArrayList<>();
        @Override public Request load(Callback<List<Group>> callback) {
            callbacks.add(callback); FakeRequest request = new FakeRequest(); requests.add(request); return request;
        }
        @Override public void close() { }
    }
    private static final class FakeRequest implements GroupsRepository.Request {
        boolean cancelled;
        @Override public void cancel() { cancelled = true; }
    }
}
