package com.vktea.menu;

import static org.junit.Assert.*;
import static org.robolectric.Shadows.shadowOf;

import android.os.Bundle;
import android.os.Looper;
import android.view.View;
import android.view.ViewGroup;

import androidx.appcompat.app.AlertDialog;
import androidx.appcompat.app.AppCompatActivity;
import androidx.recyclerview.widget.RecyclerView;

import com.vktea.R;

import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.Robolectric;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.android.controller.ActivityController;
import org.robolectric.annotation.Config;
import org.robolectric.annotation.LooperMode;
import org.robolectric.shadows.ShadowDialog;

import java.util.Arrays;
import java.util.List;
import java.util.concurrent.atomic.AtomicReference;

@RunWith(RobolectricTestRunner.class)
@Config(sdk = 28, qualifiers = "w360dp-h800dp-mdpi")
@LooperMode(LooperMode.Mode.PAUSED)
public class MenuOrderDialogTest {
    private ActivityController<Host> controller;
    private List<MenuEntry> defaults;
    private AtomicReference<List<MenuEntry>> saved;

    @Before public void setUp() {
        controller = Robolectric.buildActivity(Host.class).setup().visible();
        defaults = Arrays.asList(
                new MenuEntry(R.id.menu_news, R.drawable.ic_menu_news, R.string.section_news),
                new MenuEntry(R.id.menu_messages, R.drawable.ic_menu_messages, R.string.section_messages),
                new MenuEntry(R.id.menu_settings, R.drawable.ic_menu_settings, R.string.section_settings));
        saved = new AtomicReference<>();
    }

    @After public void cleanup() { controller.close(); }

    @Test public void arrowsCancelSaveAndResetAreIndependent() {
        MenuOrderDialog.show(controller.get(), defaults, defaults, saved::set);
        AlertDialog dialog = (AlertDialog) ShadowDialog.getLatestDialog();
        settle(dialog);
        RecyclerView list = findList(dialog.getWindow().getDecorView());
        assertNotNull(list);
        RecyclerView.ViewHolder first = list.findViewHolderForAdapterPosition(0);
        assertNotNull(first);
        View up = first.itemView.findViewById(R.id.order_up);
        View down = first.itemView.findViewById(R.id.order_down);
        assertFalse(up.isEnabled());
        assertTrue(down.isEnabled());
        assertTrue(down.getContentDescription().toString().contains(controller.get().getString(R.string.section_news)));
        down.performClick();
        dialog.getButton(AlertDialog.BUTTON_NEGATIVE).performClick();
        shadowOf(Looper.getMainLooper()).idle();
        assertNull(saved.get());

        MenuOrderDialog.show(controller.get(), defaults, defaults, saved::set);
        dialog = (AlertDialog) ShadowDialog.getLatestDialog();
        settle(dialog);
        list = findList(dialog.getWindow().getDecorView());
        list.findViewHolderForAdapterPosition(0).itemView.findViewById(R.id.order_down).performClick();
        dialog.getButton(AlertDialog.BUTTON_POSITIVE).performClick();
        shadowOf(Looper.getMainLooper()).idle();
        assertNotNull(saved.get());
        assertEquals(R.id.menu_messages, saved.get().get(0).id);
        assertEquals(R.id.menu_news, saved.get().get(1).id);

        MenuOrderDialog.show(controller.get(), saved.get(), defaults, saved::set);
        dialog = (AlertDialog) ShadowDialog.getLatestDialog();
        settle(dialog);
        dialog.getButton(AlertDialog.BUTTON_NEUTRAL).performClick();
        shadowOf(Looper.getMainLooper()).idle();
        assertTrue(dialog.isShowing());
        dialog.getButton(AlertDialog.BUTTON_POSITIVE).performClick();
        shadowOf(Looper.getMainLooper()).idle();
        assertEquals(defaults, saved.get());
    }

    private static RecyclerView findList(View view) {
        if (view instanceof RecyclerView) return (RecyclerView) view;
        if (view instanceof ViewGroup) {
            ViewGroup parent = (ViewGroup) view;
            for (int i = 0; i < parent.getChildCount(); i++) {
                RecyclerView found = findList(parent.getChildAt(i));
                if (found != null) return found;
            }
        }
        return null;
    }

    private static void settle(AlertDialog dialog) {
        for (int i = 0; i < 2; i++) {
            View root = dialog.getWindow().getDecorView();
            root.measure(View.MeasureSpec.makeMeasureSpec(360, View.MeasureSpec.EXACTLY),
                    View.MeasureSpec.makeMeasureSpec(800, View.MeasureSpec.EXACTLY));
            root.layout(0, 0, 360, 800);
            shadowOf(Looper.getMainLooper()).idle();
        }
    }

    public static class Host extends AppCompatActivity {
        @Override protected void onCreate(Bundle state) {
            setTheme(R.style.Theme_VKTea);
            super.onCreate(state);
        }
    }
}
