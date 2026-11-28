package com.vktea.menu;

import android.content.Context;
import com.vktea.auth.Session;
import com.vktea.friends.Friend;
import com.vktea.friends.FriendsError;
import com.vktea.friends.FriendsRepository;
import java.util.Calendar;
import java.util.Collections;
import java.util.List;

/** Lazy, session-scoped menu data. A failed request is retried only by an explicit action. */
public final class BirthdayController implements AutoCloseable {
    public interface Clock { Calendar now(); }
    public interface View {
        void render(BirthdayDates.Result birthdays, boolean failed);
        /** Fresh network snapshot, never the persisted friends cache. */
        default void renderFriends(List<Friend> friends, boolean loading, boolean failed) { }
    }

    private final Context context;
    private final FriendsRepository repository;
    private final Clock clock;
    private final View view;
    private FriendsRepository.Request request;
    private long sessionGeneration = -1, requestGeneration;
    private String accountId, dayKey;
    private boolean loading, attempted, closed;
    private List<Friend> friends = Collections.emptyList();

    public BirthdayController(Context context, FriendsRepository repository, Clock clock, View view) {
        this.context = context.getApplicationContext();
        this.repository = repository;
        this.clock = clock;
        this.view = view;
    }

    public void sessionChanged() {
        Session.Snapshot session = Session.snapshot(context);
        if (sessionGeneration == session.generation) return;
        cancel();
        sessionGeneration = session.generation;
        accountId = session.userId;
        dayKey = null;
        attempted = false;
        friends = Collections.emptyList();
        render(false);
    }

    public void opened() {
        if (closed) return;
        sessionChanged();
        Calendar now = clock.now();
        String date = dayKey(now);
        if (!date.equals(dayKey)) {
            cancel();
            dayKey = date;
            attempted = false;
            friends = Collections.emptyList();
            render(false);
        }
        Session.Snapshot session = Session.snapshot(context);
        if (session.token == null || session.token.isEmpty() || session.userId == null || session.userId.isEmpty()) return;
        if (!attempted && !loading) load();
    }

    public void retry() {
        if (closed || loading) return;
        sessionChanged();
        attempted = false;
        opened();
    }

    private void load() {
        final long generation = ++requestGeneration, requestedSession = sessionGeneration;
        final String requestedAccount = accountId, requestedDay = dayKey;
        loading = true;
        attempted = true;
        render(false);
        FriendsRepository.Request started = repository.load(new FriendsRepository.Callback<List<Friend>>() {
            @Override public void success(List<Friend> result) {
                if (!current(generation, requestedSession, requestedAccount, requestedDay)) return;
                loading = false;
                request = null;
                friends = result == null ? Collections.emptyList() : result;
                render(false);
            }
            @Override public void error(FriendsError ignored) {
                if (!current(generation, requestedSession, requestedAccount, requestedDay)) return;
                loading = false;
                request = null;
                friends = Collections.emptyList();
                render(true);
            }
        });
        if (loading && requestGeneration == generation) request = started;
    }

    private boolean current(long generation, long session, String user, String requestedDay) {
        Session.Snapshot now = Session.snapshot(context);
        return !closed && loading && requestGeneration == generation && now.generation == session
                && user != null && user.equals(now.userId) && now.token != null && !now.token.isEmpty()
                && requestedDay != null && requestedDay.equals(dayKey(clock.now()));
    }

    private static String dayKey(Calendar day) {
        return day.get(Calendar.ERA) + ":" + day.get(Calendar.YEAR) + ":" + day.get(Calendar.DAY_OF_YEAR);
    }
    private void render(boolean failed) {
        view.render(BirthdayDates.select(friends, clock.now()), failed);
        view.renderFriends(friends, loading, failed);
    }
    private void cancel() {
        requestGeneration++;
        loading = false;
        if (request != null) request.cancel();
        request = null;
    }
    @Override public void close() {
        closed = true;
        cancel();
        friends = Collections.emptyList();
        repository.close();
    }
}
