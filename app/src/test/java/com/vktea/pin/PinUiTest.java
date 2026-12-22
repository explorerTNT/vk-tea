package com.vktea.pin;

import static org.junit.Assert.*;
import android.view.View;
import android.view.ViewGroup;
import android.view.WindowManager;
import android.widget.Button;
import android.widget.EditText;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.Robolectric;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.android.controller.ActivityController;
import org.robolectric.annotation.Config;

@RunWith(RobolectricTestRunner.class)
@Config(sdk = 28)
public class PinUiTest {
    @Test public void acceptsOnlyFourToEightAsciiDigitsAndClearsCopiedInput() {
        assertTrue(PinUi.valid("0123".toCharArray()));
        assertTrue(PinUi.valid("12345678".toCharArray()));
        assertFalse(PinUi.valid("123".toCharArray()));
        assertFalse(PinUi.valid("123456789".toCharArray()));
        assertFalse(PinUi.valid("12a4".toCharArray()));
        EditText field = PinUi.input(RuntimeEnvironment.getApplication(), com.vktea.R.string.pin_current);
        field.setText("4567");
        char[] copy = PinUi.take(field);
        assertArrayEquals("4567".toCharArray(), copy);
        assertEquals(0, field.length());
        PinUi.wipe(copy);
        assertArrayEquals(new char[4], copy);
        assertFalse(field.isSaveEnabled());
        assertEquals(View.IMPORTANT_FOR_AUTOFILL_NO_EXCLUDE_DESCENDANTS, field.getImportantForAutofill());
    }

    @Test public void lockActivityClearsInputOnPauseAndUsesSecureWindow() {
        ActivityController<PinActivity> controller = Robolectric.buildActivity(PinActivity.class).setup();
        PinActivity activity = controller.get();
        assertNotEquals(0, activity.getWindow().getAttributes().flags & WindowManager.LayoutParams.FLAG_SECURE);
        EditText field = find(activity.getWindow().getDecorView(), EditText.class);
        assertNotNull(field);
        field.setText("1234");
        controller.pause();
        assertEquals(0, field.length());
        controller.resume();
        assertEquals(0, field.length());
        controller.pause().stop().destroy();
    }

    @SuppressWarnings("unchecked")
    private static <T extends View> T find(View root, Class<T> type) {
        if (type.isInstance(root)) return (T) root;
        if (root instanceof ViewGroup) {
            ViewGroup group = (ViewGroup) root;
            for (int i = 0; i < group.getChildCount(); i++) {
                T child = find(group.getChildAt(i), type); if (child != null) return child;
            }
        }
        return null;
    }
}
