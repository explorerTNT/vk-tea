package com.vktea.ui;

import static org.junit.Assert.*;

import androidx.core.graphics.ColorUtils;

import com.vktea.R;

import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;

import java.util.LinkedHashMap;
import java.util.Map;

@RunWith(RobolectricTestRunner.class)
@Config(sdk = 30)
public class SharePaletteContrastTest {
    @Test public void validLightCustomPaletteNeedsSurfaceInsteadOfBrandBehindActionLabels() {
        Map<String, Integer> colors = new LinkedHashMap<>(CoffeePalette.builtIns().get(0).colors);
        colors.put("brand", 0xff202020);
        colors.put("statusbar", 0xff202020);
        colors.put("root_background", 0xffffffff);
        colors.put("card_background", 0xfff8f8f8);
        colors.put("main_text", 0xff202020);
        colors.put("message_buble", 0xffeeeeee);
        colors.put("message_buble_active", 0xffdddddd);
        CoffeePalette custom = CoffeePalette.create("custom", "Synthetic light", colors);
        assertTrue(custom.hasReadableChrome());
        assertTrue(custom.hasReadableContent());
        Map<Integer, Integer> overrides = TeaColors.resourceOverrides(custom);
        int text = overrides.get(R.color.tea_custom_almost_black);
        int surface = overrides.get(R.color.tea_custom_surface);
        int secondary = overrides.get(R.color.tea_custom_surface_secondary);
        assertTrue(ColorUtils.calculateContrast(text, secondary) < 4.5);
        assertTrue(ColorUtils.calculateContrast(text, surface) >= 4.5);
    }
}
