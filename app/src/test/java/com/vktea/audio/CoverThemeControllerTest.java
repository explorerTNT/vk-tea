package com.vktea.audio;

import static org.junit.Assert.*;
import android.graphics.Bitmap;
import android.graphics.Color;
import androidx.core.graphics.ColorUtils;
import com.vktea.ui.CoffeePalette;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;
import org.robolectric.annotation.GraphicsMode;
import java.io.ByteArrayOutputStream;

@RunWith(RobolectricTestRunner.class)
@Config(sdk = 28)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
public class CoverThemeControllerTest {
    private static byte[] image(int color) {
        Bitmap bitmap = Bitmap.createBitmap(32, 32, Bitmap.Config.ARGB_8888);
        bitmap.eraseColor(color);
        ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        assertTrue(bitmap.compress(Bitmap.CompressFormat.PNG, 100, bytes));
        bitmap.recycle();
        return bytes.toByteArray();
    }

    @Test public void differentCoversProduceReadableOpaqueDistinctPalettes() {
        CoffeePalette red = CoverThemeController.derive(image(Color.RED));
        CoffeePalette blue = CoverThemeController.derive(image(Color.BLUE));
        assertNotNull(red); assertNotNull(blue);
        assertTrue(red.hasReadableChrome()); assertTrue(red.hasReadableContent());
        assertTrue(blue.hasReadableChrome()); assertTrue(blue.hasReadableContent());
        assertNotEquals(red.colors.get("accent"), blue.colors.get("accent"));
        for (CoffeePalette palette : new CoffeePalette[]{red, blue}) {
            for (int color : palette.colors.values()) assertEquals(255, Color.alpha(color));
            assertTrue(ColorUtils.calculateContrast(palette.colors.get("accent"),
                    palette.colors.get("card_background")) >= 4.5);
        }
    }

    @Test public void invalidTransparentAndOversizedDataCannotProducePalette() {
        assertNull(CoverThemeController.derive(null));
        assertNull(CoverThemeController.derive(new byte[]{1, 2, 3}));
        assertNull(CoverThemeController.derive(new byte[8 * 1024 * 1024 + 1]));
        assertNull(CoverThemeController.derive(image(Color.TRANSPARENT)));
    }
}
