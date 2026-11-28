package com.vktea.fave;

import static org.junit.Assert.*;
import static org.robolectric.Shadows.shadowOf;

import android.os.Bundle;
import android.os.Looper;
import android.view.View;
import android.widget.FrameLayout;
import android.widget.PopupMenu;

import androidx.appcompat.app.AlertDialog;
import androidx.appcompat.app.AppCompatActivity;
import androidx.recyclerview.widget.RecyclerView;

import com.vktea.R;
import com.vktea.api.VKApi;
import com.vktea.auth.Session;

import org.json.JSONObject;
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
import org.robolectric.shadows.ShadowPopupMenu;

import java.util.ArrayList;
import java.util.List;

@RunWith(RobolectricTestRunner.class)
@Config(sdk = 28)
@LooperMode(LooperMode.Mode.PAUSED)
public class FaveRemovalUiTest {
    private ActivityController<Host> controller;
    private FakeFave fragment;
    private static final List<VKApi.Callback> loads = new ArrayList<>();
    private static final List<VKApi.Callback> removals = new ArrayList<>();
    private static String method, params;

    @Before public void setUp() throws Exception {
        loads.clear(); removals.clear(); method = params = null;
        controller = Robolectric.buildActivity(Host.class).setup();
        Session.save(controller.get(), "synthetic-token", "101");
        shadowOf(Looper.getMainLooper()).idle();
        fragment = new FakeFave();
        controller.get().getSupportFragmentManager().beginTransaction().add(R.id.content, fragment).commitNow();
        loads.get(0).success(new JSONObject("{\"response\":{\"count\":1,\"items\":[{\"type\":\"post\",\"post\":{\"owner_id\":-11,\"from_id\":23,\"id\":3}}]}}"));
        shadowOf(Looper.getMainLooper()).idle();
    }

    @After public void tearDown() {
        controller.close();
        controller.get().getSharedPreferences("session", 0).edit().clear().commit();
    }

    @Test public void requiresConfirmationAndRefreshesOnlyAfterServerSuccess() throws Exception {
        AlertDialog confirm = openConfirmation();
        confirm.getButton(AlertDialog.BUTTON_NEGATIVE).performClick();
        shadowOf(Looper.getMainLooper()).idle();
        assertEquals(0, removals.size());
        confirm = openConfirmation();
        confirm.getButton(AlertDialog.BUTTON_POSITIVE).performClick();
        shadowOf(Looper.getMainLooper()).idle();
        assertEquals(1, removals.size());
        assertEquals("fave.removePost", method);
        assertEquals("id=3&owner_id=-11", params);
        removals.get(0).success(new JSONObject("{\"response\":0}"));
        shadowOf(Looper.getMainLooper()).idle();
        assertEquals(1, loads.size());
        assertEquals(1, list().getAdapter().getItemCount());
        openConfirmation().getButton(AlertDialog.BUTTON_POSITIVE).performClick();
        shadowOf(Looper.getMainLooper()).idle();
        removals.get(1).success(new JSONObject("{\"response\":1}"));
        shadowOf(Looper.getMainLooper()).idle();
        assertEquals(2, loads.size());
    }

    @Test public void staleConfirmationCannotMutateAnotherAccount() {
        AlertDialog dialog = openConfirmation();
        Session.save(controller.get(), "synthetic-other", "202");
        shadowOf(Looper.getMainLooper()).idle();
        dialog.getButton(AlertDialog.BUTTON_POSITIVE).performClick();
        shadowOf(Looper.getMainLooper()).idle();
        assertEquals(0, removals.size());
    }

    @Test public void staleRemovalResultCannotRefreshAnotherAccount() throws Exception {
        openConfirmation().getButton(AlertDialog.BUTTON_POSITIVE).performClick();
        shadowOf(Looper.getMainLooper()).idle();
        assertEquals(1, removals.size());
        Session.save(controller.get(), "synthetic-other", "202");
        shadowOf(Looper.getMainLooper()).idle();
        assertEquals(2, loads.size());
        removals.get(0).success(new JSONObject("{\"response\":1}"));
        shadowOf(Looper.getMainLooper()).idle();
        assertEquals(2, loads.size());
    }

    @SuppressWarnings({"unchecked", "rawtypes"})
    private AlertDialog openConfirmation() {
        RecyclerView list = list();
        RecyclerView.Adapter adapter = list.getAdapter();
        RecyclerView.ViewHolder holder = adapter.createViewHolder(list, 0);
        adapter.bindViewHolder(holder, 0);
        View more = holder.itemView.findViewById(R.id.fave_more);
        assertEquals(View.VISIBLE, more.getVisibility());
        more.performClick();
        PopupMenu popup = ShadowPopupMenu.getLatestPopupMenu();
        assertNotNull(popup);
        assertTrue(popup.getMenu().performIdentifierAction(1, 0));
        AlertDialog dialog = (AlertDialog) ShadowDialog.getLatestDialog();
        assertNotNull(dialog);
        return dialog;
    }

    private RecyclerView list() { return controller.get().findViewById(R.id.fave_list); }

    public static class Host extends AppCompatActivity {
        @Override protected void onCreate(Bundle state) {
            setTheme(R.style.Theme_VKTea); super.onCreate(state);
            FrameLayout root = new FrameLayout(this); root.setId(R.id.content); setContentView(root);
        }
    }

    public static class FakeFave extends FaveFragment {
        @Override protected void request(String m, String p, VKApi.Callback c) { loads.add(c); }
        @Override protected void removeRequest(String m, String p, VKApi.Callback c) {
            method = m; params = p; removals.add(c);
        }
    }
}
