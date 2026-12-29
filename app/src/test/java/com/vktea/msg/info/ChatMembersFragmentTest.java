package com.vktea.msg.info;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

import android.os.Bundle;
import android.view.View;
import android.widget.FrameLayout;
import android.widget.TextView;

import androidx.fragment.app.FragmentActivity;
import androidx.recyclerview.widget.RecyclerView;

import com.vktea.R;
import com.vktea.msg.info.ChatInfoModels.Member;

import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.Robolectric;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.android.controller.ActivityController;
import org.robolectric.annotation.Config;
import org.robolectric.annotation.LooperMode;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/** Вкладка «Участники» современной темы: строки берёт у экрана, действия возвращает ему же. */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 28)
@LooperMode(LooperMode.Mode.PAUSED)
public class ChatMembersFragmentTest {
    private ActivityController<Host> controller;
    private Host host;

    @Before public void open() {
        controller = Robolectric.buildActivity(Host.class).setup();
        host = controller.get();
    }

    @After public void close() { controller.close(); }

    private RecyclerView list() {
        RecyclerView list = host.fragment.requireView().findViewById(R.id.chat_members_list);
        list.measure(View.MeasureSpec.makeMeasureSpec(1080, View.MeasureSpec.EXACTLY),
                View.MeasureSpec.makeMeasureSpec(1920, View.MeasureSpec.EXACTLY));
        list.layout(0, 0, 1080, 1920);
        return list;
    }

    @Test public void rowsComeFromTheHostInTheirOrder() {
        host.members = ChatInfoFixtures.people(true);
        host.refreshWatchers();
        RecyclerView list = list();
        assertEquals(5, list.getAdapter().getItemCount());
        assertEquals(5, list.getChildCount());
        View first = list.getChildAt(0);
        assertEquals("Invited by owner", ((TextView) first.findViewById(R.id.chat_member_name)).getText().toString());
        assertEquals("sub 10", ((TextView) first.findViewById(R.id.chat_member_subtitle)).getText().toString());
        assertEquals(View.GONE, first.findViewById(R.id.chat_member_online).getVisibility());
        View owner = list.getChildAt(1);
        assertEquals("Owner", ((TextView) owner.findViewById(R.id.chat_member_name)).getText().toString());
        assertEquals(View.VISIBLE, owner.findViewById(R.id.chat_member_online).getVisibility());
    }

    @Test public void theTrailingButtonIsTheActionsMenuAndOnlyWhereActionsExist() {
        host.members = ChatInfoFixtures.people(true);
        host.refreshWatchers();
        RecyclerView list = list();
        View plain = list.getChildAt(0);
        assertEquals(View.VISIBLE, plain.findViewById(R.id.chat_member_remove).getVisibility());
        plain.findViewById(R.id.chat_member_remove).performClick();
        assertEquals(Collections.singletonList(10L), ids(host.actions));
        assertEquals(View.GONE, list.getChildAt(1).findViewById(R.id.chat_member_remove).getVisibility());
        list.getChildAt(1).performLongClick();
        assertEquals(1, host.actions.size());
        list.getChildAt(2).performLongClick();
        assertEquals(2, host.actions.size());
        assertEquals(42L, host.actions.get(1).id);
    }

    @Test public void tappingARowOpensTheProfile() {
        host.members = ChatInfoFixtures.people(true);
        host.refreshWatchers();
        list().getChildAt(3).performClick();
        assertEquals(Collections.singletonList(9L), host.profiles);
    }

    @Test public void nothingIsShownUntilTheHostIsReady() {
        host.ready = false;
        host.members = ChatInfoFixtures.people(true);
        host.refreshWatchers();
        assertEquals(0, list().getAdapter().getItemCount());
        host.ready = true;
        host.refreshWatchers();
        assertEquals(5, list().getAdapter().getItemCount());
    }

    @Test public void theFragmentWatchesTheHostOnlyWhileStarted() {
        assertEquals(1, host.watchers.size());
        controller.pause().stop();
        assertEquals(0, host.watchers.size());
    }

    private static List<Long> ids(List<Member> members) {
        List<Long> ids = new ArrayList<>();
        for (Member member : members) ids.add(member.id);
        return ids;
    }

    public static class Host extends FragmentActivity implements ChatMembersFragment.Host {
        boolean ready = true;
        List<Member> members = Collections.emptyList();
        final List<Member> actions = new ArrayList<>();
        final List<Long> profiles = new ArrayList<>();
        final List<Runnable> watchers = new ArrayList<>();
        ChatMembersFragment fragment;

        @Override protected void onCreate(Bundle state) {
            super.onCreate(state);
            FrameLayout content = new FrameLayout(this);
            content.setId(R.id.content);
            setContentView(content);
            fragment = ChatMembersFragment.newInstance(ChatInfoFixtures.PEER);
            getSupportFragmentManager().beginTransaction().replace(R.id.content, fragment).commitNow();
        }

        void refreshWatchers() { for (Runnable watcher : new ArrayList<>(watchers)) watcher.run(); }

        @Override public boolean ready() { return ready; }
        @Override public List<Member> members() { return members; }
        @Override public String subtitle(Member member) { return "sub " + member.id; }
        @Override public boolean actionsAvailable(Member member) { return member.id != 7; }
        @Override public void showActions(Member member) { actions.add(member); }
        @Override public void openProfile(long userId) { profiles.add(userId); }
        @Override public void watch(Runnable listener) { watchers.add(listener); }
        @Override public void unwatch(Runnable listener) { watchers.remove(listener); }
    }
}
