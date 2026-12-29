package com.vktea.ui;

import static org.junit.Assert.*;
import static org.robolectric.Shadows.shadowOf;

import android.content.Context;
import android.os.Bundle;
import android.os.Looper;
import android.view.View;
import android.widget.FrameLayout;

import androidx.appcompat.app.AppCompatActivity;
import androidx.appcompat.widget.SwitchCompat;

import com.vktea.R;
import com.vktea.api.VKApi;

import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.Robolectric;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.android.controller.ActivityController;
import org.robolectric.annotation.Config;
import org.robolectric.annotation.Implementation;
import org.robolectric.annotation.Implements;
import org.robolectric.annotation.LooperMode;

/** No account, scheduled job, permission dialog or network is touched. */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 33, shadows = MessageNotificationSettingsTest.Api.class)
@LooperMode(LooperMode.Mode.PAUSED)
public class MessageNotificationSettingsTest {
    private ActivityController<Host> controller;
    private OfflineSettings fragment;

    @Before public void setup() {
        controller = Robolectric.buildActivity(Host.class).setup();
        fragment = new OfflineSettings();
        SettingsFragment.selectSection(fragment, SettingsItems.SECTION_NOTIFICATIONS);
        controller.get().getSupportFragmentManager().beginTransaction().add(R.id.content, fragment).commitNow();
        shadowOf(Looper.getMainLooper()).idle();
    }
    @After public void close() { controller.close(); }
    private SwitchCompat toggle() { return controller.get().findViewById(R.id.settings_message_notifications); }

    @Test public void optionIsOffUntilExplicitlyEnabledAndCanBeDisabled() {
        assertFalse(toggle().isChecked());
        assertEquals(0, fragment.enableCalls);
        toggle().performClick();
        assertTrue(toggle().isChecked());
        assertEquals(1, fragment.enableCalls);
        toggle().performClick();
        assertFalse(toggle().isChecked());
        assertEquals(1, fragment.disableCalls);
    }

    @Test public void deniedPermissionNeverSchedulesAndShowsSystemSettingsHint() {
        fragment.runtimeGranted = false;
        fragment.allowed = false;
        toggle().performClick();
        assertFalse(toggle().isChecked());
        assertEquals(1, fragment.permissionRequests);
        assertEquals(0, fragment.enableCalls);
        fragment.permissionResult(false);
        assertFalse(toggle().isChecked());
        assertEquals(View.VISIBLE, controller.get().findViewById(R.id.settings_message_notifications_blocked).getVisibility());
        assertEquals(0, fragment.enableCalls);
    }

    @Test public void grantEnablesOnlyTheAccountThatRequestedIt() {
        fragment.runtimeGranted = false;
        toggle().performClick();
        fragment.runtimeGranted = true;
        fragment.permissionResult(true);
        assertTrue(toggle().isChecked());
        assertEquals(1, fragment.enableCalls);
        toggle().performClick();
        fragment.runtimeGranted = false;
        toggle().performClick();
        fragment.sessionGeneration++;
        fragment.runtimeGranted = true;
        fragment.permissionResult(true);
        assertFalse(toggle().isChecked());
        assertEquals(1, fragment.enableCalls);
    }

    @Test public void changedAccountNeverInheritsPendingPermissionEvenWithReusedGeneration() {
        fragment.runtimeGranted = false;
        toggle().performClick();
        fragment.accountId = "2";
        fragment.runtimeGranted = true;
        fragment.permissionResult(true);
        assertFalse(toggle().isChecked());
        assertEquals(0, fragment.enableCalls);
    }

    @Test public void disabledSystemNotificationsAndMissingSessionDoNotSchedule() {
        fragment.allowed = false;
        toggle().performClick();
        assertFalse(toggle().isChecked());
        assertEquals(View.VISIBLE, controller.get().findViewById(R.id.settings_message_notifications_blocked).getVisibility());
        assertEquals(0, fragment.enableCalls);
        fragment.allowed = true;
        fragment.sessionValid = false;
        toggle().performClick();
        assertFalse(toggle().isChecked());
        assertEquals(0, fragment.enableCalls);
    }

    @Test public void schedulerFailureRestoresOffState() {
        fragment.failEnable = true;
        toggle().performClick();
        assertFalse(toggle().isChecked());
        assertEquals(1, fragment.enableCalls);
    }

    public static final class OfflineSettings extends SettingsFragment {
        boolean enabled, runtimeGranted = true, allowed = true, sessionValid = true, failEnable;
        long sessionGeneration = 1;
        String accountId = "1";
        int permissionRequests, enableCalls, disableCalls;
        void permissionResult(boolean granted) { onNotificationPermissionResult(granted); }
        @Override protected boolean hasNotificationSession() { return sessionValid; }
        @Override protected long notificationSessionGeneration() { return sessionGeneration; }
        @Override protected String notificationAccountId() { return accountId; }
        @Override protected boolean hasNotificationRuntimePermission() { return runtimeGranted; }
        @Override protected boolean canPostNotifications() { return allowed; }
        @Override protected void requestNotificationRuntimePermission() { permissionRequests++; }
        @Override protected boolean messageNotificationsEnabled() { return enabled; }
        @Override protected void setMessageNotificationsEnabled(boolean value) {
            if (value) { enableCalls++; if (!failEnable) enabled = true; }
            else { disableCalls++; enabled = false; }
        }
    }

    public static class Host extends AppCompatActivity {
        @Override protected void onCreate(Bundle state) {
            setTheme(R.style.Theme_VKTea);
            super.onCreate(state);
            FrameLayout root = new FrameLayout(this);
            root.setId(R.id.content);
            setContentView(root);
        }
    }

    @Implements(value = VKApi.class, isInAndroidSdk = false)
    public static class Api {
        @Implementation protected static void get(Context context, String method, String params, VKApi.Callback callback) { }
    }
}
