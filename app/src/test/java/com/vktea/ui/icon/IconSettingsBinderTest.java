package com.vktea.ui.icon;

import static org.junit.Assert.*;
import static org.robolectric.Shadows.shadowOf;

import android.os.Looper;
import android.widget.RadioButton;
import android.widget.RadioGroup;
import androidx.appcompat.app.AlertDialog;
import androidx.appcompat.app.AppCompatActivity;
import com.vktea.R;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.Robolectric;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.android.controller.ActivityController;
import org.robolectric.annotation.Config;

@RunWith(RobolectricTestRunner.class)
@Config(sdk = 28)
public class IconSettingsBinderTest {
    private static final class FakeStore implements IconSettingsBinder.Store {
        String selection = IconManager.DEFAULT;
        int calls;
        boolean accept = true;
        @Override public String selected() { return selection; }
        @Override public boolean select(String id) { calls++; if (accept) selection = id; return accept; }
    }

    @Test public void showsFourNamedPreviewsAndSelectionAndCancelDoesNotApply() {
        try (ActivityController<AppCompatActivity> controller = Robolectric.buildActivity(AppCompatActivity.class).setup()) {
            FakeStore store = new FakeStore(); store.selection = IconManager.NIGHT;
            AlertDialog dialog = IconSettingsBinder.show(controller.get(), store, null);
            RadioGroup choices = dialog.findViewById(R.id.launcher_icon_options);
            assertNotNull(choices); assertEquals(4, choices.getChildCount());
            assertEquals(R.id.launcher_icon_option_night, choices.getCheckedRadioButtonId());
            for (int i = 0; i < choices.getChildCount(); i++) {
                RadioButton button = (RadioButton) choices.getChildAt(i);
                assertTrue(button.isFocusable());
                assertTrue(button.getText().length() > 0);
                assertNotNull(button.getCompoundDrawablesRelative()[2]);
            }
            choices.check(R.id.launcher_icon_option_mint);
            dialog.getButton(AlertDialog.BUTTON_NEGATIVE).performClick();
            assertEquals(0, store.calls); assertEquals(IconManager.NIGHT, store.selection);
        }
    }

    @Test public void applyUsesChosenIdAndRefreshesStateEvenAfterFailure() {
        try (ActivityController<AppCompatActivity> controller = Robolectric.buildActivity(AppCompatActivity.class).setup()) {
            FakeStore store = new FakeStore(); final int[] changes = {0};
            AlertDialog dialog = IconSettingsBinder.show(controller.get(), store, () -> changes[0]++);
            RadioGroup choices = dialog.findViewById(R.id.launcher_icon_options);
            choices.check(R.id.launcher_icon_option_tea);
            assertEquals(R.id.launcher_icon_option_tea, choices.getCheckedRadioButtonId());
            dialog.getButton(AlertDialog.BUTTON_POSITIVE).performClick();
            shadowOf(Looper.getMainLooper()).idle();
            assertEquals(IconManager.TEA, store.selection); assertEquals(1, changes[0]);

            store.accept = false;
            dialog = IconSettingsBinder.show(controller.get(), store, () -> changes[0]++);
            choices = dialog.findViewById(R.id.launcher_icon_options);
            choices.check(R.id.launcher_icon_option_default);
            dialog.getButton(AlertDialog.BUTTON_POSITIVE).performClick();
            shadowOf(Looper.getMainLooper()).idle();
            assertEquals(IconManager.TEA, store.selection); assertEquals(2, changes[0]);
        }
    }
}
