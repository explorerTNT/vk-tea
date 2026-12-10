package com.vktea.feed;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotEquals;

import android.content.Context;
import android.content.ContextWrapper;
import android.content.res.Resources;
import android.graphics.Color;
import android.graphics.drawable.ColorDrawable;
import android.util.TypedValue;
import android.view.ContextThemeWrapper;
import android.widget.ImageView;

import com.vktea.R;

import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.annotation.Config;

/** Image placeholders follow the host screen palette without changing image scaling. */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 28)
public class PostPhotoViewThemeTest {
    @Test public void placeholderUsesLightDarkAndBuiltInPalettes() {
        ContextThemeWrapper light = themed(R.style.TeaPaletteDefault);
        int lightColor = background(new PostPhotoView(light));
        assertEquals(light.getResources().getColor(R.color.page_background, light.getTheme()), lightColor);

        ContextThemeWrapper dark = themed(R.style.TeaPaletteDefault, R.style.TeaPaletteNight);
        assertEquals(0xff0f0f0f, background(new PostPhotoView(dark)));
        assertNotEquals(lightColor, background(new PostPhotoView(dark)));
        ContextThemeWrapper amoled = themed(R.style.TeaPaletteDefault, R.style.TeaPaletteNight, R.style.TeaPaletteAMOLED);
        PostPhotoView view = new PostPhotoView(amoled);
        assertEquals(Color.BLACK, background(view));
        assertEquals(ImageView.ScaleType.FIT_CENTER, view.getScaleType());
    }

    @Test public void placeholderUsesRuntimeCustomPaletteResource() {
        ContextThemeWrapper custom = themed(R.style.TeaPaletteDefault, R.style.TeaPaletteCustom);
        TypedValue value = new TypedValue();
        custom.getTheme().resolveAttribute(R.attr.teaPageBackground, value, true);
        int overriddenId = value.resourceId;
        assertNotEquals(0, overriddenId);
        Resources base = custom.getResources();
        Resources override = new Resources(base.getAssets(), base.getDisplayMetrics(), base.getConfiguration()) {
            @Override public int getColor(int id, Theme theme) throws NotFoundException {
                return id == overriddenId ? 0xff29374b : super.getColor(id, theme);
            }
        };
        Context runtimePalette = new ContextWrapper(custom) {
            @Override public Resources getResources() { return override; }
        };
        assertEquals(0xff29374b, background(new PostPhotoView(runtimePalette)));
    }

    private static ContextThemeWrapper themed(int... overlays) {
        ContextThemeWrapper context = new ContextThemeWrapper(RuntimeEnvironment.getApplication(), R.style.Theme_VKTea);
        for (int overlay : overlays) context.getTheme().applyStyle(overlay, true);
        return context;
    }
    private static int background(PostPhotoView view) { return ((ColorDrawable) view.getBackground()).getColor(); }
}
