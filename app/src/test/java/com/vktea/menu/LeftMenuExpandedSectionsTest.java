package com.vktea.menu;

import static org.junit.Assert.*;

import android.content.Context;
import android.view.ContextThemeWrapper;
import android.view.View;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.TextView;

import androidx.recyclerview.widget.RecyclerView;

import com.vktea.R;
import com.vktea.auth.Session;
import com.vktea.friends.Friend;
import com.vktea.groups.Group;

import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.annotation.Config;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;

@RunWith(RobolectricTestRunner.class)
@Config(sdk = 28)
public class LeftMenuExpandedSectionsTest {
    private static Friend friend(long id, boolean online) {
        return new Friend(id, "Друг" + id, "", "", online, false, 0, 0, "");
    }
    private static Group group(long id) {
        return new Group(id, "Группа" + id, "", "", "", "group", 0, false, 0, 0, false);
    }
    private static List<MenuEntry> entries() {
        return new ArrayList<>(Arrays.asList(
                new MenuEntry(R.id.menu_friends, R.drawable.ic_menu_friends, R.string.section_friends),
                new MenuEntry(R.id.menu_groups, R.drawable.ic_menu_communities, R.string.section_groups),
                new MenuEntry(R.id.menu_news, R.drawable.ic_menu_news, R.string.section_news)));
    }
    private static RecyclerView.ViewHolder bind(LeftMenuAdapter adapter, int position) {
        Context context = new ContextThemeWrapper(RuntimeEnvironment.getApplication(), R.style.Theme_VKTea);
        RecyclerView.ViewHolder holder = adapter.onCreateViewHolder(new FrameLayout(context), adapter.getItemViewType(position));
        adapter.onBindViewHolder(holder, position);
        return holder;
    }
    @Test public void amoledRowsKeepTheirPaletteOnPreAndroid11() {
        ContextThemeWrapper context = new ContextThemeWrapper(RuntimeEnvironment.getApplication(), R.style.Theme_VKTea);
        context.getTheme().applyStyle(R.style.TeaPaletteNight, true);
        context.getTheme().applyStyle(R.style.TeaPaletteAMOLED, true);
        LeftMenuAdapter adapter = new LeftMenuAdapter(entries(), null, R.id.menu_friends);
        RecyclerView.ViewHolder selected = adapter.onCreateViewHolder(new FrameLayout(context), adapter.getItemViewType(2));
        adapter.onBindViewHolder(selected, 2);
        assertEquals(0xff30383f, ((android.graphics.drawable.ColorDrawable) selected.itemView.getBackground()).getColor());
        assertEquals(0xff91b9df, ((TextView) selected.itemView.findViewById(R.id.menu_title)).getCurrentTextColor());
        RecyclerView.ViewHolder normal = adapter.onCreateViewHolder(new FrameLayout(context), adapter.getItemViewType(3));
        adapter.onBindViewHolder(normal, 3);
        assertEquals(0xff000000, ((android.graphics.drawable.ColorDrawable) normal.itemView.getBackground()).getColor());
        assertEquals(0xffe4e8ec, ((TextView) normal.itemView.findViewById(R.id.menu_title)).getCurrentTextColor());
    }

    @Test public void expandedFriendsAreBoundedAndActionsStayIndependent() {
        List<MenuEntry> entries = entries();
        final int[] toggled = {0}, refreshed = {0};
        final long[] opened = {0};
        LeftMenuAdapter adapter = new LeftMenuAdapter(entries, ignored -> {}, R.id.menu_friends);
        adapter.setExpandableActions(() -> toggled[0]++, () -> {}, () -> refreshed[0]++, () -> {}, id -> opened[0] = id, id -> {});
        adapter.setFriendsSection(true, false, false, Arrays.asList(friend(1, true), friend(2, false),
                friend(3, false), friend(4, false), friend(5, false), friend(6, true), friend(7, true),
                friend(8, true), friend(9, true), friend(10, true)));
        RecyclerView.ViewHolder holder = bind(adapter, 2);
        LinearLayout rows = holder.itemView.findViewById(R.id.menu_expanded_rows);
        assertEquals(5, rows.getChildCount());
        assertTrue(rows.getChildAt(0).getContentDescription().toString().contains("онлайн"));
        assertTrue(rows.getChildAt(1).getContentDescription().toString().contains("Друг6"));
        assertTrue(rows.getChildAt(4).getContentDescription().toString().contains("Друг9"));
        holder.itemView.findViewById(R.id.menu_expand).performClick();
        holder.itemView.findViewById(R.id.menu_expanded_refresh).performClick();
        rows.getChildAt(0).performClick();
        assertEquals(1, toggled[0]); assertEquals(1, refreshed[0]); assertEquals(1, opened[0]);
        adapter.onViewRecycled(holder);
        assertEquals(0, rows.getChildCount());
    }

    @Test public void styleBMenuKeepsExpandedSectionActions() {
        Context app = RuntimeEnvironment.getApplication();
        app.getSharedPreferences("appearance", Context.MODE_PRIVATE).edit().putBoolean("style_b", true).commit();
        try {
            int[] toggled = {0}; long[] opened = {0};
            LeftMenuAdapter adapter = new LeftMenuAdapter(entries(), ignored -> {}, R.id.menu_friends);
            adapter.setExpandableActions(() -> toggled[0]++, () -> {}, () -> {}, () -> {}, id -> opened[0] = id, id -> {});
            adapter.setFriendsSection(true, false, false, Collections.singletonList(friend(12, true)));
            RecyclerView.ViewHolder header = bind(adapter, 1);
            assertEquals(View.GONE, header.itemView.findViewById(R.id.menu_header_cover).getVisibility());
            RecyclerView.ViewHolder holder = bind(adapter, 2);
            assertTrue(holder.itemView.findViewById(R.id.menu_entry_primary).getBackground()
                    instanceof android.graphics.drawable.RippleDrawable);
            LinearLayout rows = holder.itemView.findViewById(R.id.menu_expanded_rows);
            assertEquals(1, rows.getChildCount());
            holder.itemView.findViewById(R.id.menu_expand).performClick();
            rows.getChildAt(0).performClick();
            assertEquals(1, toggled[0]);
            assertEquals(12, opened[0]);
        } finally {
            app.getSharedPreferences("appearance", Context.MODE_PRIVATE).edit().remove("style_b").commit();
        }
    }

    @Test public void refreshReplacesOnlineSnapshotAndEmptyStateExcludesOfflineFriends() {
        LeftMenuAdapter adapter = new LeftMenuAdapter(entries(), null, 0);
        adapter.setExpandableActions(() -> {}, () -> {}, () -> {}, () -> {}, id -> {}, id -> {});
        adapter.setFriendsSection(true, false, false, Arrays.asList(friend(1, true), friend(2, false)));
        RecyclerView.ViewHolder holder = bind(adapter, 2);
        LinearLayout rows = holder.itemView.findViewById(R.id.menu_expanded_rows);
        assertEquals(1, rows.getChildCount());
        assertTrue(rows.getChildAt(0).getContentDescription().toString().contains("Друг1"));

        adapter.setFriendsSection(true, false, false, Arrays.asList(friend(1, false), friend(2, true)));
        adapter.onBindViewHolder(holder, 2);
        assertEquals(1, rows.getChildCount());
        assertTrue(rows.getChildAt(0).getContentDescription().toString().contains("Друг2"));

        adapter.setFriendsSection(true, false, false, Arrays.asList(friend(1, false), friend(2, false)));
        adapter.onBindViewHolder(holder, 2);
        assertEquals(0, rows.getChildCount());
        assertEquals(RuntimeEnvironment.getApplication().getString(R.string.menu_section_empty_friends),
                ((TextView) holder.itemView.findViewById(R.id.menu_expanded_status)).getText().toString());
    }

    @Test public void reorderingKeepsSectionIdentityAndCounterPosition() {
        List<MenuEntry> entries = entries(); entries.get(1).counter = 12;
        LeftMenuAdapter adapter = new LeftMenuAdapter(entries, null, R.id.menu_groups);
        adapter.setExpandableActions(() -> {}, () -> {}, () -> {}, () -> {}, id -> {}, id -> {});
        adapter.setGroupsSection(true, false, false, Collections.singletonList(group(123)));
        adapter.applyOrder(Arrays.asList(entries.get(1), entries.get(0), entries.get(2)));
        RecyclerView.ViewHolder first = bind(adapter, 2);
        TextView title = first.itemView.findViewById(R.id.menu_title);
        TextView counter = first.itemView.findViewById(R.id.menu_counter);
        assertEquals(RuntimeEnvironment.getApplication().getString(R.string.section_groups), title.getText().toString());
        assertEquals("12", counter.getText().toString());
        assertEquals(1, ((LinearLayout) first.itemView.findViewById(R.id.menu_expanded_rows)).getChildCount());
        RecyclerView.ViewHolder second = bind(adapter, 3);
        assertEquals(View.GONE, second.itemView.findViewById(R.id.menu_expanded_content).getVisibility());
        assertEquals(6, adapter.getItemCount());
    }

    @Test public void loadingErrorAndEmptyHaveRetryStates() {
        LeftMenuAdapter adapter = new LeftMenuAdapter(entries(), null, 0);
        adapter.setExpandableActions(() -> {}, () -> {}, () -> {}, () -> {}, id -> {}, id -> {});
        adapter.setFriendsSection(true, true, false, Collections.emptyList());
        RecyclerView.ViewHolder holder = bind(adapter, 2);
        assertFalse(holder.itemView.findViewById(R.id.menu_expanded_refresh).isEnabled());
        adapter.setFriendsSection(true, false, true, Collections.emptyList());
        adapter.onBindViewHolder(holder, 2);
        assertTrue(holder.itemView.findViewById(R.id.menu_expanded_refresh).isEnabled());
        assertEquals(RuntimeEnvironment.getApplication().getString(R.string.menu_section_error),
                ((TextView) holder.itemView.findViewById(R.id.menu_expanded_status)).getText().toString());
        adapter.setFriendsSection(true, false, false, Collections.emptyList());
        adapter.onBindViewHolder(holder, 2);
        assertEquals(RuntimeEnvironment.getApplication().getString(R.string.menu_section_empty_friends),
                ((TextView) holder.itemView.findViewById(R.id.menu_expanded_status)).getText().toString());
    }

    @Test public void staleRowsAndControlsCannotActBeforeRebind() {
        Context context = RuntimeEnvironment.getApplication();
        Session.save(context, "synthetic", "41");
        long source = Session.generation();
        long[] opened = {0}; int[] toggled = {0}, refreshed = {0};
        LeftMenuAdapter adapter = new LeftMenuAdapter(entries(), null, 0);
        adapter.setExpandableActions(() -> toggled[0]++, () -> {}, () -> refreshed[0]++, () -> {}, id -> opened[0] = id, id -> {});
        adapter.setFriendsSection(true, false, false, Collections.singletonList(friend(1, true)), source);
        RecyclerView.ViewHolder holder = bind(adapter, 2);
        View staleRow = ((LinearLayout) holder.itemView.findViewById(R.id.menu_expanded_rows)).getChildAt(0);
        View staleToggle = holder.itemView.findViewById(R.id.menu_expand);
        View staleRefresh = holder.itemView.findViewById(R.id.menu_expanded_refresh);
        adapter.setFriendsSection(false, false, false, Collections.emptyList(), source);
        staleRow.performClick(); staleToggle.performClick(); staleRefresh.performClick();
        assertEquals(0, opened[0]); assertEquals(0, toggled[0]); assertEquals(0, refreshed[0]);
        adapter.setFriendsSection(true, false, false, Collections.singletonList(friend(1, true)), source);
        adapter.onBindViewHolder(holder, 2);
        View oldSnapshot = ((LinearLayout) holder.itemView.findViewById(R.id.menu_expanded_rows)).getChildAt(0);
        adapter.setFriendsSection(true, true, false, Collections.singletonList(friend(1, true)), source);
        oldSnapshot.performClick();
        assertEquals(0, opened[0]);
        adapter.setFriendsSection(true, false, false, Collections.singletonList(friend(1, true)), source);
        adapter.onBindViewHolder(holder, 2);
        View oldSession = ((LinearLayout) holder.itemView.findViewById(R.id.menu_expanded_rows)).getChildAt(0);
        Session.save(context, "new-synthetic", "41");
        oldSession.performClick();
        assertEquals(0, opened[0]);
    }

    @Test public void staleGroupAndBirthdayRowsCannotActAfterSnapshotChanges() {
        Context context = RuntimeEnvironment.getApplication();
        Session.save(context, "synthetic", "41");
        long source = Session.generation();
        long[] opened = {0};
        LeftMenuAdapter adapter = new LeftMenuAdapter(entries(), null, 0);
        adapter.setExpandableActions(() -> {}, () -> {}, () -> {}, () -> {}, id -> {}, id -> opened[0] = id);
        adapter.setGroupsSection(true, false, false, Collections.singletonList(group(123)), source);
        RecyclerView.ViewHolder groupHolder = bind(adapter, 3);
        View staleGroup = ((LinearLayout) groupHolder.itemView.findViewById(R.id.menu_expanded_rows)).getChildAt(0);
        adapter.setGroupsSection(true, false, false, Collections.emptyList(), source);
        staleGroup.performClick(); assertEquals(0, opened[0]);

        adapter.setBirthdayActions(id -> opened[0] = id, () -> {});
        BirthdayDates.Result birthday = new BirthdayDates.Result(false, Collections.singletonList(friend(12, false)));
        adapter.setBirthdays(birthday, false, source);
        RecyclerView.ViewHolder header = bind(adapter, 1);
        View staleBirthday = ((LinearLayout) header.itemView.findViewById(R.id.menu_birthdays_people)).getChildAt(0);
        adapter.setBirthdays(birthday, false, source);
        staleBirthday.performClick(); assertEquals(0, opened[0]);
    }
}
