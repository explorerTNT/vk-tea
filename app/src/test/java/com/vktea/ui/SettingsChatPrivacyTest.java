package com.vktea.ui;

import static org.junit.Assert.*;
import static org.robolectric.Shadows.shadowOf;

import android.content.Context;
import android.os.Bundle;
import android.os.Looper;
import android.widget.FrameLayout;
import androidx.appcompat.app.AppCompatActivity;
import androidx.appcompat.widget.SwitchCompat;
import com.vktea.R;
import com.vktea.api.VKApi;
import com.vktea.msg.ChatPrivacyPreferences;
import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.Robolectric;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.android.controller.ActivityController;
import org.robolectric.annotation.Config;
import org.robolectric.annotation.Implementation;
import org.robolectric.annotation.Implements;
import org.robolectric.annotation.LooperMode;

@RunWith(RobolectricTestRunner.class)
@Config(sdk = 28, shadows = SettingsChatPrivacyTest.Api.class)
@LooperMode(LooperMode.Mode.PAUSED)
public class SettingsChatPrivacyTest {
    private Context context;
    private ActivityController<Host> controller;

    @Before public void setup() {
        context = RuntimeEnvironment.getApplication();
        context.getSharedPreferences("settings", Context.MODE_PRIVATE).edit().clear().commit();
        controller = Robolectric.buildActivity(Host.class).setup();
        controller.get().getSupportFragmentManager().beginTransaction()
                .add(R.id.content, new SettingsFragment()).commitNow();
        shadowOf(Looper.getMainLooper()).idle();
    }

    @After public void cleanup() {
        controller.close();
        context.getSharedPreferences("settings", Context.MODE_PRIVATE).edit().clear().commit();
    }

    @Test public void togglePersistsAndRestoresAcrossViewRecreation() {
        SwitchCompat toggle = controller.get().findViewById(R.id.settings_hide_read_receipts);
        assertFalse(toggle.isChecked());
        toggle.performClick();
        assertTrue(toggle.isChecked());
        assertTrue(ChatPrivacyPreferences.hideReadReceipts(context));
        controller.recreate();
        shadowOf(Looper.getMainLooper()).idle();
        toggle = controller.get().findViewById(R.id.settings_hide_read_receipts);
        assertNotNull(toggle);
        assertTrue(toggle.isChecked());
        toggle.performClick();
        assertFalse(toggle.isChecked());
        assertFalse(ChatPrivacyPreferences.hideReadReceipts(context));
    }

    public static class Host extends AppCompatActivity {
        @Override protected void onCreate(Bundle state) {
            setTheme(R.style.Theme_VKTea); super.onCreate(state);
            FrameLayout root = new FrameLayout(this); root.setId(R.id.content); setContentView(root);
        }
    }

    @Implements(value = VKApi.class, isInAndroidSdk = false)
    public static class Api {
        @Implementation protected static void get(Context context, String method, String params, VKApi.Callback callback) { }
    }
}
