package com.vktea.ui;

import static org.junit.Assert.*;
import android.content.Context;
import android.view.LayoutInflater;
import android.view.View;
import androidx.appcompat.widget.SwitchCompat;
import com.google.android.material.tabs.TabLayout;
import com.vktea.R;
import org.junit.After;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.Robolectric;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.annotation.Config;
import java.util.concurrent.atomic.AtomicInteger;

@RunWith(RobolectricTestRunner.class)
@Config(sdk = 28)
public class StyleBCardsTest {
    @After public void cleanup() {
        RuntimeEnvironment.getApplication().getSharedPreferences("appearance", Context.MODE_PRIVATE).edit().clear().commit();
    }

    @Test public void styledSettingsSwitchAndTabsRemainInteractive() {
        RuntimeEnvironment.getApplication().getSharedPreferences("appearance", Context.MODE_PRIVATE)
                .edit().putBoolean("style_b", true).commit();
        try (org.robolectric.android.controller.ActivityController<TeaActivity> controller =
                     Robolectric.buildActivity(TeaActivity.class).setup()) {
            View settings = LayoutInflater.from(controller.get()).inflate(R.layout.item_settings_switch, null, false);
            SwitchCompat toggle = settings.findViewById(R.id.settings_row_switch);
            boolean previous = toggle.isChecked();
            java.util.concurrent.atomic.AtomicBoolean notified = new java.util.concurrent.atomic.AtomicBoolean();
            toggle.setOnCheckedChangeListener((button, checked) -> notified.set(true));
            StyleBCards.card(toggle, true, 12, 4);
            // CompoundButton.performClick can return false without an OnClickListener,
            // even though it toggles and dispatches its checked-change listener.
            toggle.performClick();
            assertEquals(!previous, toggle.isChecked());
            assertTrue(notified.get());

            TabLayout tabs = new TabLayout(controller.get());
            tabs.addTab(tabs.newTab().setText("Все"));
            tabs.addTab(tabs.newTab().setText("Онлайн"));
            AtomicInteger selected = new AtomicInteger(-1);
            tabs.addOnTabSelectedListener(new TabLayout.OnTabSelectedListener() {
                @Override public void onTabSelected(TabLayout.Tab tab) { selected.set(tab.getPosition()); }
                @Override public void onTabUnselected(TabLayout.Tab tab) { }
                @Override public void onTabReselected(TabLayout.Tab tab) { }
            });
            StyleBCards.tabs(tabs);
            tabs.selectTab(tabs.getTabAt(1));
            assertEquals(1, selected.get());
            assertEquals(1, tabs.getSelectedTabPosition());
        }
    }
}
