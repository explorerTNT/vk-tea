package com.vktea.pin;

import static org.junit.Assert.*;

import android.net.Uri;
import androidx.appcompat.app.AppCompatActivity;
import com.vktea.auth.Session;
import com.vktea.msg.ChatFileSender;
import java.lang.reflect.Field;
import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.Robolectric;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.android.controller.ActivityController;
import org.robolectric.annotation.Config;
import org.robolectric.annotation.LooperMode;

@RunWith(RobolectricTestRunner.class)
@Config(sdk = 28)
@LooperMode(LooperMode.Mode.PAUSED)
public class PinFileResultTest {
    @Before public void setup() {
        PinGuard.resetForTests();
        PinGuard.setStateReaderForTests(context -> PinStore.State.ENABLED);
        PinGuard.unlock();
    }
    @After public void cleanup() { PinGuard.resetForTests(); }

    @Test public void delayedFileIsNeverConsumedWhileLockedAndExpiresWithoutGrant() throws Exception {
        try (ActivityController<AppCompatActivity> controller = Robolectric.buildActivity(AppCompatActivity.class).create()) {
            AppCompatActivity activity = controller.get();
            Session.save(activity, "synthetic-token", "41");
            ChatFileSender sender = new ChatFileSender(activity, 2, null);
            controller.start().resume();
            set(sender, "pickerSession", Session.generation());
            set(sender, "pendingPickerUri", Uri.parse("content://invalid.example/private"));
            PinGuard.screenOffForTests(activity);
            sender.onActivityResumed();
            assertTrue("locked result must stay untouched", sender.pickerPending());
            PinGuard.screenOnForTests();
            PinGuard.unlock();
            sender.onActivityResumed();
            assertFalse("missing URI grant must cancel result", sender.pickerPending());
            assertNull("ungranted URI must not reach the confirmation", org.robolectric.shadows.ShadowAlertDialog.getLatestAlertDialog());
            sender.close();
        }
    }

    @Test public void restoredPickerHasNoReusableUriAndClearsAfterUnlock() throws Exception {
        try (ActivityController<AppCompatActivity> controller = Robolectric.buildActivity(AppCompatActivity.class).create()) {
            AppCompatActivity activity = controller.get();
            ChatFileSender sender = new ChatFileSender(activity, 2, null);
            controller.start().resume();
            sender.pickerRestoredWithoutResult();
            assertTrue(sender.pickerPending());
            sender.onActivityResumed();
            assertFalse(sender.pickerPending());
            sender.close();
        }
    }

    private static void set(Object target, String name, Object value) throws Exception {
        Field field = target.getClass().getDeclaredField(name); field.setAccessible(true); field.set(target, value);
    }
}
