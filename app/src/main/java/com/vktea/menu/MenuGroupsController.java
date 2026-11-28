package com.vktea.menu;

import android.content.Context;
import com.vktea.auth.Session;
import com.vktea.groups.Group;
import com.vktea.groups.GroupsError;
import com.vktea.groups.GroupsRepository;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/** Session-bound, on-demand read-only community preview for the drawer. */
public final class MenuGroupsController implements AutoCloseable {
    public interface View { void render(boolean expanded, boolean loading, boolean failed, List<Group> groups); }
    private final Context context;
    private final GroupsRepository repository;
    private final View view;
    private GroupsRepository.Request request;
    private long sessionGeneration = -1, requestGeneration;
    private String account;
    private boolean expanded, loading, attempted, failed, closed;
    private List<Group> groups = Collections.emptyList();

    public MenuGroupsController(Context context, GroupsRepository repository, View view) {
        this.context = context.getApplicationContext();
        this.repository = repository;
        this.view = view;
    }

    public void sessionChanged() {
        Session.Snapshot snapshot = Session.snapshot(context);
        if (sessionGeneration == snapshot.generation) return;
        cancel();
        sessionGeneration = snapshot.generation;
        account = snapshot.userId;
        expanded = attempted = failed = false;
        groups = Collections.emptyList();
        render();
    }

    public void toggle() {
        if (closed) return;
        sessionChanged();
        expanded = !expanded;
        render();
        if (expanded && !attempted && !loading) load();
    }

    public void refresh() {
        if (closed || loading) return;
        sessionChanged();
        if (expanded) load();
    }

    private void load() {
        Session.Snapshot snapshot = Session.snapshot(context);
        if (snapshot.generation != sessionGeneration || snapshot.userId == null || snapshot.userId.isEmpty()
                || snapshot.token == null || snapshot.token.isEmpty()) return;
        final long generation = ++requestGeneration, session = sessionGeneration;
        final String user = account;
        loading = attempted = true;
        failed = false;
        render();
        GroupsRepository.Request started = repository.loadPreview(new GroupsRepository.Callback<List<Group>>() {
            @Override public void success(List<Group> result) {
                if (!current(generation, session, user)) return;
                loading = false;
                request = null;
                groups = result == null ? Collections.emptyList()
                        : Collections.unmodifiableList(new ArrayList<>(result.subList(0, Math.min(5, result.size()))));
                render();
            }
            @Override public void error(GroupsError ignored) {
                if (!current(generation, session, user)) return;
                loading = false;
                request = null;
                failed = true;
                groups = Collections.emptyList();
                render();
            }
        });
        if (loading && generation == requestGeneration) request = started;
    }

    private boolean current(long generation, long session, String user) {
        Session.Snapshot now = Session.snapshot(context);
        return !closed && loading && requestGeneration == generation && now.generation == session
                && user != null && user.equals(now.userId) && now.token != null && !now.token.isEmpty();
    }

    private void render() { view.render(expanded, loading, failed, groups); }
    private void cancel() {
        requestGeneration++;
        loading = false;
        if (request != null) request.cancel();
        request = null;
    }
    @Override public void close() {
        closed = true;
        cancel();
        groups = Collections.emptyList();
        repository.close();
    }
}
