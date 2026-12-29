package com.vktea.ui;

import static org.junit.Assert.*;

import android.app.Activity;
import android.content.Context;
import android.content.SharedPreferences;
import android.graphics.Color;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.ColorDrawable;
import android.graphics.drawable.Drawable;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ContextThemeWrapper;
import android.widget.ImageView;
import androidx.core.widget.ImageViewCompat;
import com.vktea.R;
import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.Robolectric;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.annotation.Config;
import java.util.LinkedHashMap;
import java.util.Map;

@RunWith(RobolectricTestRunner.class)
@Config(sdk = 28)
public class AppearancePaletteTest {
    private Context app;
    private SharedPreferences appearance, legacy;

    @Before public void setup() {
        app = RuntimeEnvironment.getApplication();
        appearance = app.getSharedPreferences("appearance", Context.MODE_PRIVATE);
        legacy = app.getSharedPreferences("settings", Context.MODE_PRIVATE);
        appearance.edit().clear().commit(); legacy.edit().clear().commit();
    }
    @After public void cleanup() {
        appearance.edit().clear().commit(); legacy.edit().clear().commit();
        androidx.appcompat.app.AppCompatDelegate.setDefaultNightMode(androidx.appcompat.app.AppCompatDelegate.MODE_NIGHT_FOLLOW_SYSTEM);
    }

    @Test public void builtInPalettesHaveReadableChromeAndContent() {
        for (CoffeePalette palette : CoffeePalette.builtIns()) {
            assertTrue(palette.id, palette.hasReadableChrome());
            assertTrue(palette.id, palette.hasReadableContent());
        }
    }

    @Test public void existingDarkPreferenceMigratesWithoutOverwritingOtherSettings() {
        legacy.edit().putBoolean("dark_theme", true).putBoolean("unrelated", true).commit();
        assertEquals(AppearanceSettings.DARK, AppearanceSettings.getMode(app));
        AppearanceSettings.setMode(app, AppearanceSettings.LIGHT);
        assertEquals(AppearanceSettings.LIGHT, AppearanceSettings.getMode(app));
        assertTrue(legacy.getBoolean("unrelated", false));
        appearance.edit().clear().commit();
        legacy.edit().putBoolean("dark_theme", false).commit();
        assertEquals(AppearanceSettings.LIGHT, AppearanceSettings.getMode(app));
    }

    @Test public void builtInSelectionAndModePersistAndRejectImpersonation() {
        Activity activity = Robolectric.buildActivity(Activity.class).create().get();
        CoffeePalette blue = CoffeePalette.builtIns().get(2);
        AppearanceSettings.setPalette(activity, blue);
        assertEquals("dark_blue", AppearanceSettings.getPalette(app).id);
        assertEquals(AppearanceSettings.DARK, AppearanceSettings.getMode(app));
        Map<String,Integer> edited = new LinkedHashMap<>(blue.colors);
        edited.put("root_background", 0xff101010);
        assertThrows(IllegalArgumentException.class, () -> AppearanceSettings.setPalette(activity,
                CoffeePalette.create("dark_blue", "Fake", edited)));
        AppearanceSettings.setMode(app, AppearanceSettings.LIGHT);
        assertNull(AppearanceSettings.getPalette(app));
        assertEquals(AppearanceSettings.LIGHT, AppearanceSettings.getMode(app));
    }

    @Test public void knownPalettesResolveDifferentColorsAndDrawablesOnAndroidNine() {
        ContextThemeWrapper context = new ContextThemeWrapper(app, R.style.Theme_VKTea);
        context.getTheme().applyStyle(R.style.TeaPaletteDefault, true);
        context.getTheme().applyStyle(R.style.TeaPaletteNight, true);
        assertEquals(0xff171819, TeaColors.get(context, R.color.bg_card));
        context.getTheme().applyStyle(R.style.TeaPaletteAMOLED, true);
        assertEquals(Color.BLACK, TeaColors.get(context, R.color.bg_card));
        GradientDrawable bubble = (GradientDrawable) context.getDrawable(R.drawable.bg_comment_bubble);
        assertEquals(Color.BLACK, bubble.getColor().getDefaultColor());
        context.getTheme().applyStyle(R.style.TeaPaletteBlue, true);
        assertEquals(0xff15202b, TeaColors.get(context, R.color.bg_card));
        assertEquals(0xff10171f, TeaColors.get(context, R.color.bg_window));
        assertFalse(AppearanceSettings.supportsCustomPalettes());
    }

    @Test @Config(qualifiers = "night") public void darkChromeUsesPaletteAcrossToolbarAndWindow() {
        AppearanceSettings.setMode(app, AppearanceSettings.DARK);
        try (org.robolectric.android.controller.ActivityController<TeaActivity> controller =
                     Robolectric.buildActivity(TeaActivity.class).setup()) {
            TeaActivity activity = controller.get();
            int brand = TeaColors.get(activity, R.color.brand_bar);
            assertEquals(0xff242728, brand);
            assertEquals(brand, activity.getWindow().getStatusBarColor());

            View toolbar = LayoutInflater.from(activity).inflate(R.layout.view_toolbar, null, false);
            assertEquals(brand, backgroundColor(toolbar.getBackground()));
            ImageView search = toolbar.findViewById(R.id.toolbar_search);
            assertEquals(Color.WHITE, ImageViewCompat.getImageTintList(search).getDefaultColor());
            View newPost = LayoutInflater.from(activity).inflate(R.layout.activity_new_post, null, false);
            assertEquals(brand, backgroundColor(newPost.findViewById(R.id.newpost_toolbar).getBackground()));
        }
    }

    private static int backgroundColor(Drawable drawable) {
        if (drawable instanceof ColorDrawable) return ((ColorDrawable) drawable).getColor();
        if (drawable instanceof com.google.android.material.shape.MaterialShapeDrawable)
            return ((com.google.android.material.shape.MaterialShapeDrawable) drawable).getFillColor().getDefaultColor();
        throw new AssertionError("Unexpected background " + drawable);
    }

    @Test public void searchSettingsAndGroupNoticesUseSelectedPalette() {
        ContextThemeWrapper context = new ContextThemeWrapper(app, R.style.Theme_VKTea);
        context.getTheme().applyStyle(R.style.TeaPaletteDefault, true);
        context.getTheme().applyStyle(R.style.TeaPaletteNight, true);
        context.getTheme().applyStyle(R.style.TeaPaletteAMOLED, true);
        LayoutInflater inflater = LayoutInflater.from(context);
        View search = inflater.inflate(R.layout.activity_search, null, false);
        assertEquals(TeaColors.get(context, R.color.vk_blue),
                ((android.widget.TextView) search.findViewById(R.id.search_people_filters)).getCurrentTextColor());
        View settings = inflater.inflate(R.layout.item_settings_action, null, false);
        assertEquals(TeaColors.get(context, R.color.almost_black),
                ((android.widget.TextView) settings.findViewById(R.id.settings_row_title)).getCurrentTextColor());
        View settingsRow = inflater.inflate(R.layout.item_settings_switch, null, false);
        assertEquals(TeaColors.get(context, R.color.almost_black),
                ((android.widget.TextView) settingsRow.findViewById(R.id.settings_row_title)).getCurrentTextColor());
        View groups = inflater.inflate(R.layout.fragment_groups, null, false);
        assertEquals(TeaColors.get(context, R.color.post_time),
                ((android.widget.TextView) groups.findViewById(R.id.groups_cache_notice)).getCurrentTextColor());
    }

    @Test public void failedCustomApplicationRestoresPriorChoiceEvenAfterPendingCleared() {
        Activity activity = Robolectric.buildActivity(Activity.class).create().get();
        appearance.edit().putString("theme_mode", "dark").putString("palette_id", "custom")
                .putBoolean("fallback_available", true).putString("previous_mode", "dark")
                .putString("previous_id", "dark_blue").putString("previous_name", "").commit();
        AppearanceSettings.recoverFailedPalette(activity);
        assertEquals("dark_blue", AppearanceSettings.getPalette(app).id);
        assertEquals(AppearanceSettings.DARK, AppearanceSettings.getMode(app));
        assertFalse(appearance.getBoolean("fallback_available", false));
    }

    @Test public void unreadableCustomIsRejectedAndCorruptStorageIgnored() {
        Map<String,Integer> colors = new LinkedHashMap<>(CoffeePalette.builtIns().get(0).colors);
        colors.put("main_text", colors.get("card_background"));
        CoffeePalette unsafe = CoffeePalette.create("custom", "Unsafe", colors);
        assertFalse(unsafe.hasReadableContent());
        Activity activity = Robolectric.buildActivity(Activity.class).create().get();
        assertThrows(IllegalArgumentException.class, () -> AppearanceSettings.setPalette(activity, unsafe));
        SharedPreferences.Editor edit = appearance.edit().putString("palette_id", "custom").putString("palette_name", "Unsafe");
        for (String key : CoffeePalette.KEYS) edit.putInt("palette_" + key, colors.get(key));
        edit.commit();
        assertNull(AppearanceSettings.getPalette(app));
        appearance.edit().putInt("palette_id", 42).commit();
        assertNull(AppearanceSettings.getPalette(app));
    }

    @Test @Config(sdk = 30) public void customPaletteOverridesUseDistinctUnqualifiedResources() {
        assertTrue(AppearanceSettings.supportsCustomPalettes());
        CoffeePalette palette = CoffeePalette.builtIns().get(0);
        Map<Integer,Integer> overrides = TeaColors.resourceOverrides(palette);
        assertEquals(palette.colors.get("main_text"), overrides.get(R.color.tea_custom_almost_black));
        assertEquals(palette.colors.get("root_background"), overrides.get(R.color.tea_custom_page_background));
    }
}
