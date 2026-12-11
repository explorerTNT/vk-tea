package com.vktea.ui;

import static org.junit.Assert.*;

import android.content.Context;
import androidx.appcompat.app.AppCompatDelegate;
import com.vktea.R;
import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.Robolectric;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.annotation.Config;

@RunWith(RobolectricTestRunner.class)
@Config(sdk = 28)
public class StyleBAppearanceTest {
    private Context app;

    @Before public void setup() {
        app = RuntimeEnvironment.getApplication();
        app.getSharedPreferences("appearance", Context.MODE_PRIVATE).edit().clear().commit();
        app.getSharedPreferences("settings", Context.MODE_PRIVATE).edit().clear().commit();
    }

    @After public void cleanup() {
        app.getSharedPreferences("appearance", Context.MODE_PRIVATE).edit().clear().commit();
        AppCompatDelegate.setDefaultNightMode(AppCompatDelegate.MODE_NIGHT_FOLLOW_SYSTEM);
    }

    @Test public void actionButtonHasDistinctDisabledAndKeyboardFocusStates() {
        app.getSharedPreferences("appearance", Context.MODE_PRIVATE).edit().putBoolean("style_b", true).commit();
        try (org.robolectric.android.controller.ActivityController<TeaActivity> controller =
                     Robolectric.buildActivity(TeaActivity.class).setup()) {
            android.graphics.drawable.Drawable background = androidx.core.content.ContextCompat.getDrawable(
                    controller.get(), R.drawable.style_b_auth_button).mutate();
            assertTrue(background instanceof android.graphics.drawable.RippleDrawable);
            android.graphics.drawable.Drawable content = ((android.graphics.drawable.RippleDrawable) background).getDrawable(0);
            assertTrue(content instanceof android.graphics.drawable.StateListDrawable);
            android.graphics.drawable.StateListDrawable states = (android.graphics.drawable.StateListDrawable) content;
            states.setState(new int[]{android.R.attr.state_enabled});
            android.graphics.drawable.Drawable normal = states.getCurrent();
            states.setState(new int[]{android.R.attr.state_enabled, android.R.attr.state_focused});
            assertNotSame(normal, states.getCurrent());
            states.setState(new int[]{});
            assertNotSame(normal, states.getCurrent());
        }
    }

    @Test @Config(sdk = 30) public void coverThemeDefaultsOffAndMalformedValueIsSafe() {
        assertFalse(AppearanceSettings.isCoverThemeEnabled(app));
        app.getSharedPreferences("appearance", Context.MODE_PRIVATE).edit().putString("cover_theme", "invalid").commit();
        assertFalse(AppearanceSettings.isCoverThemeEnabled(app));
    }

    @Test @Config(sdk = 30) public void coverColorsDoNotOverwriteSavedManualAppearance() {
        app.getSharedPreferences("appearance", Context.MODE_PRIVATE).edit()
                .putBoolean("cover_theme", true).putString("theme_mode", "dark")
                .putString("palette_id", "amoled").commit();
        CoffeePalette cover = CoffeePalette.builtIns().get(0);
        try {
            AppearanceSettings.publishCoverPalette(app, cover);
            assertEquals("amoled", AppearanceSettings.getPalette(app).id);
            assertEquals(AppearanceSettings.DARK, AppearanceSettings.getMode(app));
            AppearanceSettings.publishCoverPalette(app, null);
            assertEquals("amoled", AppearanceSettings.getPalette(app).id);
            assertEquals(AppearanceSettings.DARK, AppearanceSettings.getMode(app));
            assertFalse(AppearanceSettings.hasCoverPalette(app));
        } finally { AppearanceSettings.publishCoverPalette(app, null); }
    }

    @Test @Config(sdk = 30) public void coverChangeWaitsWhileFullscreenViewerIsActive() {
        app.getSharedPreferences("appearance", Context.MODE_PRIVATE).edit().putBoolean("cover_theme", true).commit();
        long before = AppearanceSettings.paletteRevision(app);
        AppearanceSettings.enterMediaViewer();
        try {
            AppearanceSettings.publishCoverPalette(app, CoffeePalette.builtIns().get(0));
            assertEquals(before, AppearanceSettings.paletteRevision(app));
            assertFalse(AppearanceSettings.hasCoverPalette(app));
        } finally {
            AppearanceSettings.leaveMediaViewer(app);
            org.robolectric.Shadows.shadowOf(android.os.Looper.getMainLooper()).idle();
            AppearanceSettings.publishCoverPalette(app, null);
        }
    }

    @Test public void styleBIsOptInAndPreservesPreviousModeAndPalette() {
        try (org.robolectric.android.controller.ActivityController<TeaActivity> controller =
                     Robolectric.buildActivity(TeaActivity.class).setup()) {
            TeaActivity activity = controller.get();
            assertFalse(AppearanceSettings.isStyleB(activity));
            CoffeePalette original = CoffeePalette.builtIns().get(2);
            AppearanceSettings.setPalette(activity, original);
            AppearanceSettings.setStyleB(activity, true);
            assertTrue(AppearanceSettings.isStyleB(app));
            assertEquals(original.id, AppearanceSettings.getPalette(app).id);
            assertEquals(AppearanceSettings.DARK, AppearanceSettings.getMode(app));
            assertEquals(AppCompatDelegate.MODE_NIGHT_YES, AppCompatDelegate.getDefaultNightMode());
            assertTrue(AppearanceSettings.applyPalette(activity));
            assertEquals(0xff141119, TeaColors.get(activity, R.color.page_background));
            assertEquals(0xffc69aff, TeaColors.get(activity, R.color.vk_blue));
            AppearanceSettings.setStyleB(activity, false);
            assertFalse(AppearanceSettings.isStyleB(app));
            assertEquals(original.id, AppearanceSettings.getPalette(app).id);
        }
    }
    @Test public void disablingStyleBRestoresLightMode() {
        AppearanceSettings.setMode(app, AppearanceSettings.LIGHT);
        try (org.robolectric.android.controller.ActivityController<TeaActivity> controller =
                     Robolectric.buildActivity(TeaActivity.class).setup()) {
            TeaActivity activity = controller.get();
            AppearanceSettings.setStyleB(activity, true);
            assertEquals(AppearanceSettings.LIGHT, AppearanceSettings.getMode(app));
            assertEquals(AppCompatDelegate.MODE_NIGHT_YES, AppCompatDelegate.getDefaultNightMode());
            AppearanceSettings.setStyleB(activity, false);
            assertEquals(AppearanceSettings.LIGHT, AppearanceSettings.getMode(app));
            assertEquals(AppCompatDelegate.MODE_NIGHT_NO, AppCompatDelegate.getDefaultNightMode());
        }
    }

    @Test public void styleBPreservesTranslucentWindowBackground() {
        try (org.robolectric.android.controller.ActivityController<TeaActivity> controller =
                     Robolectric.buildActivity(TeaActivity.class).setup()) {
            TeaActivity activity = controller.get();
            activity.setTheme(R.style.Theme_VKTea_AudioExport);
            android.graphics.drawable.ColorDrawable transparent =
                    new android.graphics.drawable.ColorDrawable(android.graphics.Color.TRANSPARENT);
            activity.getWindow().setBackgroundDrawable(transparent);
            AppearanceSettings.setStyleB(activity, true);
            assertTrue(AppearanceSettings.applyPalette(activity));
            assertEquals(android.graphics.Color.TRANSPARENT,
                    ((android.graphics.drawable.ColorDrawable)
                            activity.getWindow().getDecorView().getBackground()).getColor());
        }
    }

}
