package com.vktea;

import static org.junit.Assert.*;
import static org.robolectric.Shadows.shadowOf;
import android.content.ComponentName;
import android.content.Context;
import android.os.Looper;
import android.view.View;
import android.widget.ImageView;
import android.widget.TextView;
import androidx.recyclerview.widget.RecyclerView;
import com.vktea.audio.AudioPlaybackService;
import com.vktea.auth.Session;
import com.vktea.menu.LeftMenuAdapter;
import com.vktea.menu.MenuEntry;
import org.json.JSONObject;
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
import java.util.List;

/** Synthetic session transitions; no real account or external network. */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 28, shadows = {MainActivityCountersTest.Api.class, MainActivityCountersTest.Updates.class})
@LooperMode(LooperMode.Mode.PAUSED)
public class MainActivitySessionUiTest {
    private Context context;
    private ActivityController<MainActivity> controller;
    @Before public void setup() {
        context = RuntimeEnvironment.getApplication();
        context.getSharedPreferences("session", Context.MODE_PRIVATE).edit().clear().commit();
        Session.save(context, "synthetic-account-a", "101");
        MainActivityCountersTest.Api.profiles.clear(); MainActivityCountersTest.Api.counters.clear();
        shadowOf(RuntimeEnvironment.getApplication()).declareComponentUnbindable(new ComponentName(context, AudioPlaybackService.class));
        controller = Robolectric.buildActivity(MainActivity.class).setup().visible(); idle();
    }
    @After public void close() {
        controller.close(); context.getSharedPreferences("session", Context.MODE_PRIVATE).edit().clear().commit(); idle();
    }
    @Test public void tokenRefreshKeepsHeaderAndBadgeButAccountChangeClearsThem() throws Exception {
        MainActivityCountersTest.Api.profiles.get(0).success(profile(101, "Account A", 3, 2));
        MainActivityCountersTest.Api.counters.get(0).success(counters(3, 2)); idle();
        LeftMenuAdapter adapter = ReflectionHelpers.getField(controller.get(), "menuAdapter");
        RecyclerView menu = controller.get().findViewById(R.id.left_menu);
        RecyclerView.ViewHolder header = adapter.onCreateViewHolder(menu, adapter.getItemViewType(1));
        adapter.onBindViewHolder(header, 1);
        assertEquals("Account A User", text(header, R.id.menu_header_name));
        assertEquals("5", badge().getText().toString());
        Session.save(context, "synthetic-refreshed-a", "101"); idle();
        adapter.onBindViewHolder(header, 1);
        assertEquals("Account A User", text(header, R.id.menu_header_name));
        assertEquals("5", badge().getText().toString());
        assertEquals(2, MainActivityCountersTest.Api.profiles.size());
        assertEquals(2, MainActivityCountersTest.Api.counters.size());
        ((ImageView) header.itemView.findViewById(R.id.menu_header_avatar)).setImageResource(R.drawable.ic_menu_friends);
        Session.save(context, "synthetic-account-b", "202"); idle();
        adapter.onBindViewHolder(header, 1);
        assertEquals(controller.get().getString(R.string.menu_user_name), text(header, R.id.menu_header_name));
        assertEquals(controller.get().getString(R.string.menu_user_status), text(header, R.id.menu_header_status));
        assertNull(((ImageView) header.itemView.findViewById(R.id.menu_header_avatar)).getDrawable());
        assertNotNull(((ImageView) header.itemView.findViewById(R.id.menu_header_cover)).getDrawable());
        assertEquals(View.GONE, badge().getVisibility());
        List<MenuEntry> entries = ReflectionHelpers.getField(controller.get(), "menu");
        for (MenuEntry entry : entries) assertEquals(0, entry.counter);
        MainActivityCountersTest.Api.profiles.get(1).success(profile(101, "Old", 7, 7)); idle();
        adapter.onBindViewHolder(header, 1);
        assertEquals(controller.get().getString(R.string.menu_user_name), text(header, R.id.menu_header_name));
    }
    @Test public void sessionChangeWhileStoppedClearsHeaderWhenActivityResumes() throws Exception {
        MainActivityCountersTest.Api.profiles.get(0).success(profile(101, "Account A", 1, 1)); idle();
        controller.pause().stop(); Session.save(context, "synthetic-account-b", "202"); idle();
        controller.start().resume(); idle();
        LeftMenuAdapter adapter = ReflectionHelpers.getField(controller.get(), "menuAdapter");
        RecyclerView menu = controller.get().findViewById(R.id.left_menu);
        RecyclerView.ViewHolder header = adapter.onCreateViewHolder(menu, adapter.getItemViewType(1));
        adapter.onBindViewHolder(header, 1);
        assertEquals(controller.get().getString(R.string.menu_user_name), text(header, R.id.menu_header_name));
        assertEquals(View.GONE, badge().getVisibility());
    }

    @Test public void styleBPlacesMiniPlayerBelowContentWhileClassicKeepsItInDrawer() {
        android.content.SharedPreferences appearance = context.getSharedPreferences("appearance", Context.MODE_PRIVATE);
        boolean existed = appearance.contains("style_b");
        boolean previous = appearance.getBoolean("style_b", false);
        try {
            appearance.edit().putBoolean("style_b", false).commit();
            controller.recreate();
            MainActivity classic = controller.get();
            assertNull(classic.findViewById(R.id.style_b_bottom_bar));
            assertSame(classic.findViewById(R.id.left_menu_drawer),
                    classic.findViewById(R.id.audio_mini_player).getParent());

            appearance.edit().putBoolean("style_b", true).commit();
            controller.recreate();
            MainActivity styleB = controller.get();
            View mini = styleB.findViewById(R.id.audio_mini_player);
            android.view.ViewGroup main = (android.view.ViewGroup) styleB.findViewById(R.id.content).getParent();
            assertSame(main, mini.getParent());
            assertTrue(main.indexOfChild(mini) > main.indexOfChild(styleB.findViewById(R.id.content)));
            View bar = styleB.findViewById(R.id.style_b_bottom_bar);
            assertNotNull(bar);
            assertSame(main, bar.getParent());
            assertTrue(main.indexOfChild(bar) > main.indexOfChild(mini));
            assertEquals(android.view.ViewGroup.LayoutParams.WRAP_CONTENT,
                    mini.findViewById(R.id.audio_mini_open).getLayoutParams().height);
            assertTrue(bar.findViewById(R.id.style_b_nav_messages).performClick());
            idle();
            styleB.getSupportFragmentManager().executePendingTransactions();
            assertTrue(styleB.getSupportFragmentManager().findFragmentById(R.id.content)
                    instanceof com.vktea.msg.DialogsFragment);
            assertTrue(bar.findViewById(R.id.style_b_nav_messages).isSelected());
            assertTrue(bar.findViewById(R.id.style_b_nav_groups).performClick());
            idle();
            styleB.getSupportFragmentManager().executePendingTransactions();
            assertTrue(styleB.getSupportFragmentManager().findFragmentById(R.id.content)
                    instanceof com.vktea.groups.GroupsFragment);
            assertTrue(bar.findViewById(R.id.style_b_nav_groups).isSelected());
            androidx.fragment.app.Fragment groups = styleB.getSupportFragmentManager().findFragmentById(R.id.content);
            assertTrue(bar.findViewById(R.id.style_b_nav_groups).performClick());
            idle();
            styleB.getSupportFragmentManager().executePendingTransactions();
            assertSame(groups, styleB.getSupportFragmentManager().findFragmentById(R.id.content));
            assertTrue(bar.findViewById(R.id.style_b_nav_profile).performClick());
            idle();
            styleB.getSupportFragmentManager().executePendingTransactions();
            assertTrue(styleB.getSupportFragmentManager().findFragmentById(R.id.content)
                    instanceof com.vktea.feed.ProfileFragment);
            assertEquals(1, styleB.getSupportFragmentManager().getBackStackEntryCount());
            assertTrue(bar.findViewById(R.id.style_b_nav_profile).performClick());
            idle();
            styleB.getSupportFragmentManager().executePendingTransactions();
            assertEquals(1, styleB.getSupportFragmentManager().getBackStackEntryCount());
            assertTrue(bar.findViewById(R.id.style_b_nav_messages).performClick());
            idle();
            styleB.getSupportFragmentManager().executePendingTransactions();
            assertEquals(0, styleB.getSupportFragmentManager().getBackStackEntryCount());
            assertTrue(styleB.getSupportFragmentManager().findFragmentById(R.id.content)
                    instanceof com.vktea.msg.DialogsFragment);
        } finally {
            android.content.SharedPreferences.Editor restore = appearance.edit();
            if (existed) restore.putBoolean("style_b", previous); else restore.remove("style_b");
            restore.commit();
        }
    }

    @Test public void styleBFastTapsDrawerAndSearchPreserveTheCorrectFragmentAndStack() {
        android.content.SharedPreferences prefs = context.getSharedPreferences("appearance", Context.MODE_PRIVATE);
        boolean existed = prefs.contains("style_b"), previous = prefs.getBoolean("style_b", false);
        try {
            prefs.edit().putBoolean("style_b", true).commit();
            controller.recreate();
            MainActivity host = controller.get();
            View bar = host.findViewById(R.id.style_b_bottom_bar);
            androidx.fragment.app.FragmentManager manager = host.getSupportFragmentManager();

            bar.findViewById(R.id.style_b_nav_profile).performClick();
            bar.findViewById(R.id.style_b_nav_profile).performClick();
            idle(); manager.executePendingTransactions();
            assertEquals(1, manager.getBackStackEntryCount());
            assertTrue(manager.findFragmentById(R.id.content) instanceof com.vktea.feed.ProfileFragment);

            bar.findViewById(R.id.style_b_nav_messages).performClick();
            bar.findViewById(R.id.style_b_nav_profile).performClick();
            bar.findViewById(R.id.style_b_nav_messages).performClick();
            idle(); manager.executePendingTransactions();
            assertEquals(0, manager.getBackStackEntryCount());
            androidx.fragment.app.Fragment messages = manager.findFragmentById(R.id.content);
            assertTrue(messages instanceof com.vktea.msg.DialogsFragment);

            bar.findViewById(R.id.style_b_nav_profile).performClick();
            idle(); manager.executePendingTransactions();
            assertEquals(1, manager.getBackStackEntryCount());
            host.onMenuClick(new MenuEntry(R.id.menu_messages, R.drawable.ic_menu_messages, R.string.section_messages));
            idle(); manager.executePendingTransactions();
            assertEquals(0, manager.getBackStackEntryCount());
            assertSame(messages, manager.findFragmentById(R.id.content));
            long visibleFragments = manager.getFragments().stream()
                    .filter(fragment -> fragment.isAdded() && fragment.getId() == R.id.content).count();
            assertEquals(1L, visibleFragments);

            CharSequence title = ((TextView) host.findViewById(R.id.toolbar_title)).getText();
            host.onMenuClick(new MenuEntry(R.id.menu_search, R.drawable.ic_menu_global_search, R.string.section_search));
            android.content.Intent search = shadowOf(host).getNextStartedActivity();
            assertEquals(com.vktea.search.SearchActivity.class.getName(), search.getComponent().getClassName());
            assertSame(messages, manager.findFragmentById(R.id.content));
            assertEquals(title.toString(), ((TextView) host.findViewById(R.id.toolbar_title)).getText().toString());
            assertTrue(bar.findViewById(R.id.style_b_nav_messages).isSelected());
        } finally {
            android.content.SharedPreferences.Editor restore = prefs.edit();
            if (existed) restore.putBoolean("style_b", previous); else restore.remove("style_b");
            restore.commit();
        }
    }
    @Test public void logoutClearsHeaderAndBadgeWithoutStartingNewRequests() throws Exception {
        MainActivityCountersTest.Api.profiles.get(0).success(profile(101, "Account A", 3, 2));
        MainActivityCountersTest.Api.counters.get(0).success(counters(3, 2)); idle();
        Session.clear(context); idle();
        LeftMenuAdapter adapter = ReflectionHelpers.getField(controller.get(), "menuAdapter");
        RecyclerView menu = controller.get().findViewById(R.id.left_menu);
        RecyclerView.ViewHolder header = adapter.onCreateViewHolder(menu, adapter.getItemViewType(1));
        adapter.onBindViewHolder(header, 1);
        assertEquals(controller.get().getString(R.string.menu_user_name), text(header, R.id.menu_header_name));
        assertEquals(View.GONE, badge().getVisibility());
        assertEquals(1, MainActivityCountersTest.Api.profiles.size());
        assertEquals(1, MainActivityCountersTest.Api.counters.size());
    }
    private TextView badge() { return controller.get().findViewById(R.id.toolbar_badge); }
    private static String text(RecyclerView.ViewHolder holder, int id) { return ((TextView) holder.itemView.findViewById(id)).getText().toString(); }
    private static void idle() { shadowOf(Looper.getMainLooper()).idle(); }
    private static JSONObject profile(long id, String name, int messages, int notifications) throws Exception {
        return new JSONObject().put("response", new org.json.JSONArray().put(new JSONObject().put("id", id)
                .put("first_name", name).put("last_name", "User").put("status", "Synthetic status")
                .put("counters", new JSONObject().put("friends", 4).put("groups", 1)
                        .put("messages", messages).put("notifications", notifications))));
    }
    private static JSONObject counters(int messages, int notifications) throws Exception {
        return new JSONObject().put("response", new JSONObject().put("messages", messages).put("notifications", notifications));
    }
}
