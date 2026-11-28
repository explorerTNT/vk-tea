package com.vktea.menu;

import static org.junit.Assert.*;

import android.content.Context;

import androidx.recyclerview.widget.RecyclerView;

import com.vktea.R;

import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.annotation.Config;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

@RunWith(RobolectricTestRunner.class)
@Config(sdk = 28)
public class MenuOrderTest {
    private Context context;
    private List<MenuEntry> defaults;

    @Before public void setUp() {
        context = RuntimeEnvironment.getApplication();
        context.getSharedPreferences("menu_order", Context.MODE_PRIVATE).edit().clear().commit();
        defaults = Arrays.asList(
                new MenuEntry(R.id.menu_news, R.drawable.ic_menu_news, R.string.section_news),
                new MenuEntry(R.id.menu_messages, R.drawable.ic_menu_messages, R.string.section_messages),
                new MenuEntry(R.id.menu_settings, R.drawable.ic_menu_settings, R.string.section_settings));
    }

    @After public void cleanup() {
        context.getSharedPreferences("menu_order", Context.MODE_PRIVATE).edit().clear().commit();
    }

    @Test public void orderSurvivesReloadAndUsesStableNames() {
        List<MenuEntry> ordered = Arrays.asList(defaults.get(2), defaults.get(0), defaults.get(1));
        MenuOrderPreferences.save(context, ordered);
        String stored = context.getSharedPreferences("menu_order", Context.MODE_PRIVATE).getString("items", "");
        assertEquals("[\"menu_settings\",\"menu_news\",\"menu_messages\"]", stored);
        assertEquals(ordered, MenuOrderPreferences.load(context, defaults));
        MenuOrderPreferences.reset(context);
        assertEquals(defaults, MenuOrderPreferences.load(context, defaults));
    }

    @Test public void removedDuplicateUnknownAndNewEntriesAreHandled() {
        context.getSharedPreferences("menu_order", Context.MODE_PRIVATE).edit()
                .putString("items", "[\"menu_messages\",\"menu_messages\",\"deleted\",\"menu_news\"]").commit();
        assertEquals(Arrays.asList(defaults.get(1), defaults.get(0), defaults.get(2)),
                MenuOrderPreferences.load(context, defaults));
        context.getSharedPreferences("menu_order", Context.MODE_PRIVATE).edit()
                .putString("items", "not json").commit();
        assertEquals(defaults, MenuOrderPreferences.load(context, defaults));
    }

    @Test public void applyingOrderKeepsEntriesAndCountersAndNotifiesMoves() {
        List<MenuEntry> shared = new ArrayList<>(defaults);
        shared.get(1).counter = 42;
        LeftMenuAdapter adapter = new LeftMenuAdapter(shared, null, R.id.menu_messages);
        final int[] moves = {0};
        adapter.registerAdapterDataObserver(new RecyclerView.AdapterDataObserver() {
            @Override public void onItemRangeMoved(int from, int to, int count) { moves[0] += count; }
        });
        adapter.applyOrder(Arrays.asList(shared.get(2), shared.get(1), shared.get(0)));
        assertEquals(R.id.menu_settings, shared.get(0).id);
        assertEquals(R.id.menu_messages, shared.get(1).id);
        assertEquals(42, shared.get(1).counter);
        assertEquals(R.id.menu_news, shared.get(2).id);
        assertTrue(moves[0] > 0);
    }
}
