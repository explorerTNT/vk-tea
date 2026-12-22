package com.vktea.pin;

import static org.junit.Assert.*;

import android.content.Context;
import android.content.SharedPreferences;
import android.graphics.drawable.ColorDrawable;
import android.view.View;
import android.view.ViewGroup;
import android.view.WindowManager;
import android.widget.EditText;

import androidx.appcompat.app.AppCompatDelegate;

import com.vktea.R;
import com.vktea.ui.AppearanceSettings;
import com.vktea.ui.CoffeePalette;
import com.vktea.ui.TeaColors;

import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.Robolectric;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.android.controller.ActivityController;
import org.robolectric.annotation.Config;

import static org.robolectric.Shadows.shadowOf;

/** Local palette and lifecycle tests; no account or PIN credentials are used. */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 28, qualifiers = "night")
public class PinAppearanceTest {
    private Context app;
    private SharedPreferences appearance;

    @Before public void setup() {
        app = RuntimeEnvironment.getApplication();
        appearance = app.getSharedPreferences("appearance", Context.MODE_PRIVATE);
        appearance.edit().clear().putString("theme_mode", "dark").commit();
        AppearanceSettings.apply(app);
        PinGuard.resetForTests();
        PinGuard.setStateReaderForTests(context -> PinStore.State.ENABLED);
    }

    @After public void cleanup() {
        PinGuard.resetForTests();
        appearance.edit().clear().commit();
        AppCompatDelegate.setDefaultNightMode(AppCompatDelegate.MODE_NIGHT_FOLLOW_SYSTEM);
    }

    @Test public void bothPinScreensUseDarkAndBuiltInPalettesWithSecureWindows() {
        checkPalette(null, 0xff242728);
        checkPalette("amoled", 0xff000000);
        checkPalette("dark_blue", 0xff1c2938);
    }

    private void checkPalette(String id, int expectedBar) {
        SharedPreferences.Editor editor = appearance.edit();
        if (id == null) editor.remove("palette_id"); else editor.putString("palette_id", id);
        editor.commit();
        try (ActivityController<PinActivity> lock = Robolectric.buildActivity(PinActivity.class).create();
             ActivityController<PinSettingsActivity> settings = Robolectric.buildActivity(PinSettingsActivity.class).create()) {
            assertEquals(expectedBar, TeaColors.get(lock.get(), R.color.brand_bar));
            assertEquals(expectedBar, lock.get().getWindow().getStatusBarColor());
            assertEquals(expectedBar, settings.get().getWindow().getStatusBarColor());
            assertEquals(TeaColors.get(lock.get(), R.color.page_background),
                    ((ColorDrawable) shadowOf(lock.get().getWindow()).getBackgroundDrawable()).getColor());
            assertEquals(TeaColors.get(settings.get(), R.color.page_background),
                    ((ColorDrawable) shadowOf(settings.get().getWindow()).getBackgroundDrawable()).getColor());
            assertNotEquals(0, lock.get().getWindow().getAttributes().flags & WindowManager.LayoutParams.FLAG_SECURE);
            assertNotEquals(0, settings.get().getWindow().getAttributes().flags & WindowManager.LayoutParams.FLAG_SECURE);
        }
    }

    @Test public void unavailableCustomPaletteFallsBackWithoutResettingSelectionOrLock() {
        CoffeePalette palette = CoffeePalette.builtIns().get(0);
        SharedPreferences.Editor editor = appearance.edit().putString("palette_id", "custom")
                .putString("palette_name", "Synthetic").putBoolean("palette_pending", true);
        for (String key : CoffeePalette.KEYS) editor.putInt("palette_" + key, palette.colors.get(key));
        editor.commit();
        assertNotNull(AppearanceSettings.getPalette(app));
        try (ActivityController<PinActivity> controller = Robolectric.buildActivity(PinActivity.class).setup()) {
            PinActivity activity = controller.get();
            assertEquals(0xff242728, activity.getWindow().getStatusBarColor());
            assertEquals(TeaColors.get(activity, R.color.page_background),
                    ((ColorDrawable) shadowOf(activity.getWindow()).getBackgroundDrawable()).getColor());
            assertTrue(PinGuard.isLocked(activity));
            assertFalse(activity.isFinishing());
            assertNotEquals(0, activity.getWindow().getAttributes().flags & WindowManager.LayoutParams.FLAG_SECURE);
            assertEquals("custom", appearance.getString("palette_id", ""));
            assertTrue(appearance.getBoolean("palette_pending", false));
            assertNotNull(findInput(activity.getWindow().getDecorView()));
        }
    }

    @Test public void malformedStylePreferenceDoesNotPreventPinScreen() {
        appearance.edit().putString("style_b", "corrupt-value").commit();
        // This is the same appearance initialization used by VKTeaApplication on startup.
        AppearanceSettings.apply(app);
        assertFalse(AppearanceSettings.isStyleB(app));
        try (ActivityController<PinActivity> controller = Robolectric.buildActivity(PinActivity.class).setup()) {
            PinActivity activity = controller.get();
            assertFalse(activity.isFinishing());
            assertNotNull(findInput(activity.getWindow().getDecorView()));
            assertTrue(PinGuard.isLocked(activity));
            assertNotEquals(0, activity.getWindow().getAttributes().flags & WindowManager.LayoutParams.FLAG_SECURE);
        }
        try (ActivityController<com.vktea.ui.TeaActivity> controller =
                     Robolectric.buildActivity(com.vktea.ui.TeaActivity.class).setup()) {
            AppearanceSettings.setStyleB(controller.get(), true);
            assertTrue(AppearanceSettings.isStyleB(app));
        }
    }

    @Test public void backgroundAndRecreationClearInputAndKeepPinGuard() {
        appearance.edit().putString("palette_id", "amoled").commit();
        ActivityController<PinActivity> first = Robolectric.buildActivity(PinActivity.class).setup();
        PinActivity old = first.get();
        EditText input = findInput(old.getWindow().getDecorView());
        assertNotNull(input); input.setText("1234");
        first.pause(); assertEquals(0, input.length()); first.stop().destroy();
        try (ActivityController<PinActivity> next = Robolectric.buildActivity(PinActivity.class).setup()) {
            assertEquals(0, findInput(next.get().getWindow().getDecorView()).length());
            assertTrue(PinGuard.isLocked(next.get()));
            assertNotEquals(0, next.get().getWindow().getAttributes().flags & WindowManager.LayoutParams.FLAG_SECURE);
            assertEquals(0xff000000, next.get().getWindow().getStatusBarColor());
        }
    }

    private static EditText findInput(View root) {
        if (root instanceof EditText) return (EditText) root;
        if (root instanceof ViewGroup) {
            ViewGroup group = (ViewGroup) root;
            for (int i = 0; i < group.getChildCount(); i++) {
                EditText child = findInput(group.getChildAt(i));
                if (child != null) return child;
            }
        }
        return null;
    }
}
