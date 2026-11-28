package com.vktea;

import static org.junit.Assert.*;
import static org.robolectric.Shadows.shadowOf;
import android.content.ComponentName;
import android.content.Context;
import android.os.Looper;
import android.widget.FrameLayout;
import androidx.recyclerview.widget.RecyclerView;
import androidx.drawerlayout.widget.DrawerLayout;
import androidx.fragment.app.Fragment;
import com.vktea.audio.AudioPlaybackService;
import com.vktea.auth.Session;
import com.vktea.feed.ProfileFragment;
import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.Robolectric;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.android.controller.ActivityController;
import org.robolectric.annotation.Config;
import org.robolectric.annotation.LooperMode;
import org.robolectric.util.ReflectionHelpers;

/** The navigation path uses a synthetic account and does not fetch real profile data. */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 28, shadows = {MainActivityCountersTest.Api.class, MainActivityCountersTest.Updates.class})
@LooperMode(LooperMode.Mode.PAUSED)
public class MainActivityBirthdayNavigationTest {
    private Context context;
    private ActivityController<Host> controller;

    @Before public void setup() {
        context = RuntimeEnvironment.getApplication();
        context.getSharedPreferences("session", Context.MODE_PRIVATE).edit().clear().commit();
        Session.save(context, "synthetic-token", "101");
        MainActivityCountersTest.Api.profiles.clear();
        MainActivityCountersTest.Api.counters.clear();
        shadowOf(RuntimeEnvironment.getApplication()).declareComponentUnbindable(new ComponentName(context, AudioPlaybackService.class));
        controller = Robolectric.buildActivity(Host.class).setup().visible();
        shadowOf(Looper.getMainLooper()).idle();
    }

    @After public void close() {
        if (controller != null) controller.close();
        context.getSharedPreferences("session", Context.MODE_PRIVATE).edit().clear().commit();
    }

    @Test public void tappingBirthdayOpensCorrectProfileAndClosesDrawer() {
        Host host = controller.get();
        TrackingDrawer drawer = new TrackingDrawer(host);
        ReflectionHelpers.setField(host, "drawer", drawer);
        ReflectionHelpers.callInstanceMethod(host, "openBirthdayProfile", ReflectionHelpers.ClassParameter.from(long.class, 42L));
        assertTrue(drawer.closed);
        assertTrue(host.opened instanceof ProfileFragment);
        assertEquals(42L, host.opened.requireArguments().getLong("user_id"));
    }

    @Test public void staleSessionCannotOpenPreviousAccountsFriend() {
        Host host = controller.get();
        TrackingDrawer drawer = new TrackingDrawer(host);
        ReflectionHelpers.setField(host, "drawer", drawer);
        Session.save(context, "another-synthetic-token", "102");
        ReflectionHelpers.callInstanceMethod(host, "openBirthdayProfile", ReflectionHelpers.ClassParameter.from(long.class, 42L));
        assertNull(host.opened);
        assertFalse(drawer.closed);
    }

    @Test public void unopenedGroupSectionStillWorksAfterAccountSwitch() {
        Host host = controller.get();
        Session.save(context, "another-synthetic-token", "102");
        shadowOf(Looper.getMainLooper()).idle();
        com.vktea.menu.LeftMenuAdapter adapter = ReflectionHelpers.getField(host, "menuAdapter");
        java.util.List<com.vktea.menu.MenuEntry> entries = ReflectionHelpers.getField(host, "menu");
        int index = -1;
        for (int i = 0; i < entries.size(); i++) if (entries.get(i).id == R.id.menu_groups) index = i + 2;
        assertTrue(index >= 0);
        RecyclerView.ViewHolder holder = adapter.onCreateViewHolder(new FrameLayout(host), adapter.getItemViewType(index));
        adapter.onBindViewHolder(holder, index);
        holder.itemView.findViewById(R.id.menu_expand).performClick();
        assertEquals(1, host.groupLoads);
    }

    public static class Host extends MainActivity {
        Fragment opened;
        int groupLoads;
        @Override public void openFragment(Fragment fragment, int titleRes) {
            opened = fragment;
            super.openFragment(fragment, titleRes);
        }
        @Override protected void subscribeCounterUpdates() { }
        @Override protected void unsubscribeCounterUpdates() { }
        @Override protected com.vktea.groups.GroupsRepository createMenuGroupsRepository() {
            return new com.vktea.groups.GroupsRepository() {
                @Override public Request load(Callback<java.util.List<com.vktea.groups.Group>> callback) {
                    groupLoads++;
                    return () -> { };
                }
                @Override public void close() { }
            };
        }
    }
    public static class TrackingDrawer extends DrawerLayout {
        boolean closed;
        TrackingDrawer(Context context) { super(context); }
        @Override public void closeDrawers() { closed = true; }
    }
}
