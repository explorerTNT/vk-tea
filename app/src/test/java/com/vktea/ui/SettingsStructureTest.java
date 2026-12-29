package com.vktea.ui;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertTrue;
import static org.robolectric.Shadows.shadowOf;

import android.app.Activity;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.os.Bundle;
import android.os.Looper;
import android.view.View;
import android.widget.FrameLayout;
import android.widget.TextView;

import androidx.appcompat.app.AlertDialog;
import androidx.appcompat.app.AppCompatActivity;
import androidx.appcompat.widget.SwitchCompat;
import androidx.fragment.app.Fragment;
import androidx.recyclerview.widget.RecyclerView;

import com.vktea.R;
import com.vktea.api.VKApi;

import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.Robolectric;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.android.controller.ActivityController;
import org.robolectric.annotation.Config;
import org.robolectric.annotation.Implementation;
import org.robolectric.annotation.Implements;
import org.robolectric.annotation.LooperMode;
import org.robolectric.shadows.ShadowDialog;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

/** Раскладка настроек: список разделов как в Coffee для классики, группы для современной темы. */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 28, shadows = SettingsStructureTest.Api.class)
@LooperMode(LooperMode.Mode.PAUSED)
public class SettingsStructureTest {
    private Context context;
    private ActivityController<Host> controller;
    private SharedPreferences appearance;

    @Before public void setup() {
        context = RuntimeEnvironment.getApplication();
        appearance = context.getSharedPreferences("appearance", Context.MODE_PRIVATE);
        appearance.edit().clear().commit();
        controller = Robolectric.buildActivity(Host.class).setup();
    }

    @After public void cleanup() {
        controller.close();
        appearance.edit().clear().commit();
    }

    private String str(int resource) { return context.getString(resource); }

    private Fragment show(Fragment fragment) {
        controller.get().getSupportFragmentManager().beginTransaction().replace(R.id.content, fragment).commitNow();
        shadowOf(Looper.getMainLooper()).idle();
        return fragment;
    }

    private static RecyclerView list(Activity activity) { return activity.findViewById(R.id.settings_list); }

    /** Надувает и заполняет строку, как это сделал бы список. */
    private static RecyclerView.ViewHolder bind(Activity activity, int index) {
        RecyclerView list = list(activity);
        RecyclerView.Adapter adapter = list.getAdapter();
        RecyclerView.ViewHolder holder = adapter.createViewHolder(list, adapter.getItemViewType(index));
        adapter.onBindViewHolder(holder, index);
        return holder;
    }

    /** Надувает каждую строку и собирает видимые заголовки. */
    private static List<String> titles(Activity activity) {
        List<String> result = new ArrayList<>();
        RecyclerView.Adapter adapter = list(activity).getAdapter();
        for (int index = 0; index < adapter.getItemCount(); index++) {
            RecyclerView.ViewHolder holder = bind(activity, index);
            // Кнопка выхода сама является строкой: её заголовок носит идентификатор settings_logout.
            View title = holder.itemView.getId() == R.id.settings_logout ? holder.itemView
                    : holder.itemView.findViewById(R.id.settings_row_title);
            if (title instanceof TextView && ((TextView) title).length() > 0
                    && title.getVisibility() == View.VISIBLE && holder.itemView.getVisibility() == View.VISIBLE) {
                result.add(((TextView) title).getText().toString());
            }
        }
        return result;
    }

    /** Строка, которой заполнение присвоило нужный идентификатор. */
    private static View rowWithId(Activity activity, int id) {
        RecyclerView.Adapter adapter = list(activity).getAdapter();
        for (int index = 0; index < adapter.getItemCount(); index++) {
            RecyclerView.ViewHolder holder = bind(activity, index);
            if (holder.itemView.getId() == id) return holder.itemView;
            View child = holder.itemView.findViewById(id);
            if (child != null) return child;
        }
        throw new AssertionError("No row with id " + id);
    }

    private static int indexOf(List<String> titles, String title) {
        int index = titles.indexOf(title);
        assertTrue("No row " + title, index >= 0);
        return index;
    }

    @Test public void classicHubFollowsTheCoffeeOrder() {
        show(new SettingsFragment());
        assertEquals(Arrays.asList(str(R.string.settings_hub_important), str(R.string.settings_hub_project),
                str(R.string.settings_hub_app), str(R.string.settings_section_appearance), str(R.string.settings_chat_privacy),
                str(R.string.settings_section_security), str(R.string.section_settings),
                str(R.string.settings_section_notifications), str(R.string.settings_section_general),
                str(R.string.settings_hub_help), str(R.string.settings_feedback), str(R.string.settings_logout_button)),
                titles(controller.get()));
    }

    @Test public void classicCardsFollowTheCoffeeBlocks() {
        SettingsFragment fragment = (SettingsFragment) show(new SettingsFragment());
        // Профиль и кнопка выхода стоят отдельными карточками.
        assertEquals(CardListDecoration.TOP | CardListDecoration.BOTTOM, fragment.blockFlags(0));
        assertEquals(CardListDecoration.TOP | CardListDecoration.BOTTOM, fragment.blockFlags(2));
        assertEquals(CardListDecoration.TOP | CardListDecoration.BOTTOM, fragment.blockFlags(15));
        // Три раздела «Настроек приложения» склеены в одну карточку.
        assertEquals(CardListDecoration.TOP, fragment.blockFlags(5));
        assertEquals(0, fragment.blockFlags(6));
        assertEquals(CardListDecoration.BOTTOM, fragment.blockFlags(7));
    }

    @Test public void hubOpensSectionsThroughTheSectionScreen() {
        show(new SettingsFragment());
        bind(controller.get(), 5).itemView.performClick();
        Intent intent = shadowOf(controller.get()).getNextStartedActivity();
        assertNotNull(intent);
        assertEquals(SettingsSectionActivity.class.getName(), intent.getComponent().getClassName());
        assertEquals(SettingsItems.SECTION_APPEARANCE, intent.getStringExtra(SettingsSectionActivity.EXTRA_SECTION));
    }

    @Test public void sectionRowsFormOneCardAndKeepTheirIds() {
        SettingsFragment fragment = (SettingsFragment) show(SettingsFragment.section(SettingsItems.SECTION_APPEARANCE));
        assertEquals(6, list(controller.get()).getAdapter().getItemCount());
        assertEquals(CardListDecoration.TOP, fragment.blockFlags(0));
        assertEquals(0, fragment.blockFlags(3) & (CardListDecoration.TOP | CardListDecoration.BOTTOM));
        assertEquals(CardListDecoration.BOTTOM, fragment.blockFlags(5));
        assertNotNull(rowWithId(controller.get(), R.id.settings_app_icon));
        assertNotNull(rowWithId(controller.get(), R.id.settings_theme_catalog));
        assertNotNull(rowWithId(controller.get(), R.id.settings_style_b_switch));
    }

    @Test public void sectionHandsHostActionsBackToTheMainScreen() {
        show(SettingsFragment.section(SettingsItems.SECTION_ABOUT));
        View updates = bind(controller.get(), 1).itemView;
        assertEquals(R.id.settings_check_updates, updates.getId());
        updates.performClick();
        assertTrue(controller.get().isFinishing());
        assertEquals(Activity.RESULT_OK, shadowOf(controller.get()).getResultCode());
        assertEquals(SettingsItems.CHECK_UPDATES,
                shadowOf(controller.get()).getResultIntent().getStringExtra(SettingsSectionActivity.EXTRA_ACTION));
    }

    @Test public void logoutAsksForConfirmation() {
        show(new SettingsFragment());
        View logout = bind(controller.get(), 15).itemView;
        assertEquals(R.id.settings_logout, logout.getId());
        logout.performClick();
        AlertDialog dialog = (AlertDialog) ShadowDialog.getLatestDialog();
        assertNotNull(dialog);
        assertTrue(dialog.isShowing());
        dialog.cancel();
    }

    @Test public void modernPageGroupsTheSections() {
        appearance.edit().putBoolean("style_b", true).commit();
        show(new SettingsFragment());
        List<String> titles = titles(controller.get());
        int look = indexOf(titles, str(R.string.settings_appearance));
        int messages = indexOf(titles, str(R.string.settings_chat_privacy));
        int notifications = indexOf(titles, str(R.string.settings_section_notifications));
        int security = indexOf(titles, str(R.string.settings_section_security));
        int about = indexOf(titles, str(R.string.settings_about));
        assertTrue(look < messages && messages < notifications && notifications < security && security < about);
        assertEquals(str(R.string.settings_dark_theme), titles.get(look + 1));
        assertEquals(str(R.string.settings_hide_read_receipts), titles.get(messages + 1));
        assertEquals(str(R.string.settings_message_notifications_title), titles.get(notifications + 1));
        assertEquals(str(R.string.settings_pin_entry), titles.get(security + 1));
        assertEquals(str(R.string.settings_logout_button), titles.get(titles.size() - 1));
    }

    @Test public void modernPageActsInPlaceAndNamesItsSwitches() {
        appearance.edit().putBoolean("style_b", true).commit();
        RecordingSettings fragment = new RecordingSettings();
        show(fragment);
        rowWithId(controller.get(), R.id.settings_check_updates).performClick();
        assertEquals(Arrays.asList(SettingsItems.CHECK_UPDATES), fragment.hostActions);
        SwitchCompat modern = (SwitchCompat) rowWithId(controller.get(), R.id.settings_style_b_switch);
        assertEquals(str(R.string.settings_style_b), modern.getContentDescription().toString());
    }

    public static class Host extends AppCompatActivity {
        @Override protected void onCreate(Bundle state) {
            setTheme(R.style.Theme_VKTea);
            super.onCreate(state);
            FrameLayout root = new FrameLayout(this);
            root.setId(R.id.content);
            setContentView(root);
        }
    }

    /** Записывает то, что фрагмент просит сделать у хоста. */
    public static class RecordingSettings extends SettingsFragment {
        final List<String> hostActions = new ArrayList<>();
        @Override protected void runHostAction(String key) { hostActions.add(key); }
    }

    @Implements(value = VKApi.class, isInAndroidSdk = false)
    public static class Api {
        @Implementation protected static void get(Context context, String method, String params, VKApi.Callback callback) { }
    }
}
