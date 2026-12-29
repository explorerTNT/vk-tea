package com.vktea.updates;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertTrue;
import static org.robolectric.Shadows.shadowOf;

import android.app.Activity;
import android.content.Intent;
import android.os.Looper;
import android.widget.TextView;

import com.vktea.R;

import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.Robolectric;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.android.controller.ActivityController;
import org.robolectric.annotation.Config;
import org.robolectric.annotation.LooperMode;
import org.robolectric.shadows.ShadowToast;

import java.time.Duration;

/** Экран «Установка» открывается установщиком и закрывается им же или по страховке. */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 28)
@LooperMode(LooperMode.Mode.PAUSED)
public class UpdateInstallActivityTest {
    private ActivityController<UpdateInstallActivity> controller;

    @Before public void reset() { UpdateInstallActivity.hide(); shadowOf(Looper.getMainLooper()).idle(); }

    @After public void tearDown() {
        if (controller != null) controller.close();
        UpdateInstallActivity.hide();
        shadowOf(Looper.getMainLooper()).idle();
    }

    @Test public void showStartsTheScreenOnce() {
        Activity host = Robolectric.buildActivity(Activity.class).setup().get();
        UpdateInstallActivity.show(host);
        shadowOf(Looper.getMainLooper()).idle();
        Intent started = shadowOf(host).getNextStartedActivity();
        assertNotNull(started);
        assertEquals(UpdateInstallActivity.class.getName(), started.getComponent().getClassName());

        controller = Robolectric.buildActivity(UpdateInstallActivity.class, started).setup();
        shadowOf(Looper.getMainLooper()).idle();
        assertTrue(UpdateInstallActivity.isShowing());
        UpdateInstallActivity.show(host);
        shadowOf(Looper.getMainLooper()).idle();
        assertEquals("повторный запрос не открывает второй экран", null, shadowOf(host).getNextStartedActivity());
    }

    @Test public void theScreenNamesWhatIsGoingOnAndAnimates() {
        open();
        UpdateInstallActivity screen = controller.get();
        TextView title = screen.findViewById(R.id.update_install_title);
        assertEquals(screen.getString(R.string.update_installing_title), title.getText().toString());
        TextView hint = screen.findViewById(R.id.update_install_hint);
        assertEquals(screen.getString(R.string.update_installing_hint), hint.getText().toString());
        InstallSteamView steam = screen.findViewById(R.id.update_install_steam);
        assertTrue(steam.isRunning());
        controller.pause();
        assertFalse(steam.isRunning());
    }

    @Test public void hideClosesTheScreen() {
        open();
        UpdateInstallActivity.hide();
        shadowOf(Looper.getMainLooper()).idle();
        assertTrue(controller.get().isFinishing());
        assertFalse(UpdateInstallActivity.isShowing());
    }

    @Test public void backClosesTheScreen() {
        open();
        controller.get().onBackPressed();
        assertTrue(controller.get().isFinishing());
    }

    @Test public void aStuckInstallationGivesUpAfterThreeMinutes() {
        open();
        shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(UpdateInstallActivity.TIMEOUT_MILLIS - 1000));
        assertFalse(controller.get().isFinishing());
        shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(2000));
        assertTrue(controller.get().isFinishing());
        assertEquals(controller.get().getString(R.string.update_installing_stuck), ShadowToast.getTextOfLatestToast());
    }

    private void open() {
        controller = Robolectric.buildActivity(UpdateInstallActivity.class).setup();
        shadowOf(Looper.getMainLooper()).idle();
    }
}
