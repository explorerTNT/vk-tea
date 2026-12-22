package com.vktea.pin;

import static org.junit.Assert.*;
import static org.robolectric.Shadows.shadowOf;

import android.os.Looper;
import android.view.View;
import android.view.ViewGroup;
import android.widget.Button;
import android.widget.EditText;
import android.widget.TextView;
import com.vktea.R;
import java.io.File;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.util.ArrayDeque;
import java.util.Queue;
import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import org.junit.After;
import org.junit.Before;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;
import org.junit.runner.RunWith;
import org.robolectric.Robolectric;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.android.controller.ActivityController;
import org.robolectric.annotation.Config;
import org.robolectric.annotation.LooperMode;

/** Local fake keystore/KDF and a manually drained executor; no real authentication. */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 28)
@LooperMode(LooperMode.Mode.PAUSED)
public class PinUiFlowTest {
    @Rule public TemporaryFolder temp = new TemporaryFolder();
    private final Queue<Runnable> tasks = new ArrayDeque<>();
    private PinStore store;
    private boolean failCreate;
    @Before public void setup() {
        PinGuard.resetForTests();
        PinStore.KeyAccess key = new PinStore.KeyAccess() {
            boolean present;
            @Override public boolean exists() { return present; }
            @Override public void delete() { present = false; }
            @Override public byte[] sign(byte[] bytes, boolean create) throws Exception {
                if (create) present = true;
                if (create && failCreate) throw new IllegalStateException("synthetic key failure");
                if (!present) throw new IllegalStateException();
                Mac mac = Mac.getInstance("HmacSHA256");
                mac.init(new SecretKeySpec(new byte[32], "HmacSHA256")); return mac.doFinal(bytes);
            }
        };
        PinStore.Clock clock = new PinStore.Clock() {
            @Override public long wall() { return 100000; }
            @Override public long elapsed() { return 10000; }
        };
        store = new PinStore(new File(temp.getRoot(), "synthetic-pin.json"), key, (pin, salt, algorithm, rounds) -> {
            MessageDigest hash = MessageDigest.getInstance("SHA-256"); hash.update(salt);
            for (char c : pin) hash.update((byte) c); return hash.digest();
        }, clock, new SecureRandom());
        PinUi.setFactoryForTests(context -> store);
        PinUi.setExecutorForTests(tasks::add);
        PinGuard.setStateReaderForTests(context -> store.state());
    }
    @After public void cleanup() {
        tasks.clear(); PinUi.setFactoryForTests(null); PinUi.setExecutorForTests(null); PinGuard.resetForTests();
        org.robolectric.RuntimeEnvironment.getApplication().getSharedPreferences("appearance", android.content.Context.MODE_PRIVATE)
                .edit().remove("style_b").commit();
    }
    private void runWork() { assertFalse(tasks.isEmpty()); tasks.remove().run(); shadowOf(Looper.getMainLooper()).idle(); }

    @Test public void setupRequiresMatchingConfirmationAndPersistsOnlyAfterExplicitSubmit() {
        ActivityController<PinSettingsActivity> controller = Robolectric.buildActivity(PinSettingsActivity.class).setup();
        PinSettingsActivity activity = controller.get(); runWork();
        EditText first = field(activity.getWindow().getDecorView(), activity.getString(R.string.pin_new));
        EditText repeated = field(activity.getWindow().getDecorView(), activity.getString(R.string.pin_confirm));
        Button save = button(activity.getWindow().getDecorView(), activity.getString(R.string.pin_set));
        first.setText("1234"); repeated.setText("1235"); save.performClick();
        assertTrue(tasks.isEmpty()); assertEquals(PinStore.State.DISABLED, store.state());
        assertEquals(0, first.length()); assertEquals(0, repeated.length());
        assertNotNull(text(activity.getWindow().getDecorView(), activity.getString(R.string.pin_mismatch)));
        first.setText("1234"); repeated.setText("1234"); save.performClick(); runWork();
        assertEquals(PinStore.State.ENABLED, store.state());
        assertEquals(PinStore.Code.OK, store.verify("1234".toCharArray()).code);
        controller.pause().stop().destroy();
    }
    @Test public void wrongPinDoesNotUnlockAndClearsEnteredDigits() {
        assertEquals(PinStore.Code.OK, store.create("1234".toCharArray()).code);
        ActivityController<PinActivity> controller = Robolectric.buildActivity(PinActivity.class).setup();
        PinActivity activity = controller.get();
        EditText input = field(activity.getWindow().getDecorView(), activity.getString(R.string.pin_current));
        input.setText("9999"); button(activity.getWindow().getDecorView(), activity.getString(R.string.pin_submit)).performClick();
        assertEquals(0, input.length()); runWork();
        assertNotNull(text(activity.getWindow().getDecorView(), activity.getString(R.string.pin_wrong)));
        assertTrue(PinGuard.isLocked(activity)); assertFalse(activity.isFinishing());
        controller.pause().stop().destroy();
    }
    @Test public void styleBWrongPinStillClearsInputAndKeepsWindowSecure() {
        org.robolectric.RuntimeEnvironment.getApplication().getSharedPreferences("appearance", android.content.Context.MODE_PRIVATE)
                .edit().putBoolean("style_b", true).commit();
        assertEquals(PinStore.Code.OK, store.create("1234".toCharArray()).code);
        ActivityController<PinActivity> controller = Robolectric.buildActivity(PinActivity.class).setup();
        PinActivity activity = controller.get();
        assertNotEquals(0, activity.getWindow().getAttributes().flags & android.view.WindowManager.LayoutParams.FLAG_SECURE);
        EditText input = field(activity.getWindow().getDecorView(), activity.getString(R.string.pin_current));
        assertFalse(input.isSaveEnabled());
        assertEquals(View.IMPORTANT_FOR_AUTOFILL_NO_EXCLUDE_DESCENDANTS, input.getImportantForAutofill());
        input.setText("9999");
        button(activity.getWindow().getDecorView(), activity.getString(R.string.pin_submit)).performClick();
        assertEquals(0, input.length());
        runWork();
        assertNotNull(text(activity.getWindow().getDecorView(), activity.getString(R.string.pin_wrong)));
        assertTrue(PinGuard.isLocked(activity));
        controller.pause().stop().destroy();
    }

    @Test public void correctResultAfterPauseCannotUnlock() {
        assertEquals(PinStore.Code.OK, store.create("1234".toCharArray()).code);
        ActivityController<PinActivity> controller = Robolectric.buildActivity(PinActivity.class).setup();
        PinActivity activity = controller.get();
        field(activity.getWindow().getDecorView(), activity.getString(R.string.pin_current)).setText("1234");
        button(activity.getWindow().getDecorView(), activity.getString(R.string.pin_submit)).performClick();
        controller.pause(); runWork();
        assertTrue(PinGuard.isLocked(activity)); assertFalse(activity.isFinishing());
        controller.stop().destroy();
    }
    @Test public void verificationAfterDestroyCannotUnlockReplacementActivity() {
        assertEquals(PinStore.Code.OK, store.create("1234".toCharArray()).code);
        ActivityController<PinActivity> first = Robolectric.buildActivity(PinActivity.class).setup();
        PinActivity old = first.get();
        field(old.getWindow().getDecorView(), old.getString(R.string.pin_current)).setText("1234");
        button(old.getWindow().getDecorView(), old.getString(R.string.pin_submit)).performClick();
        first.pause().stop().destroy(); runWork();
        ActivityController<PinActivity> second = Robolectric.buildActivity(PinActivity.class).setup();
        PinActivity current = second.get();
        assertTrue(PinGuard.isLocked(current)); assertFalse(current.isFinishing());
        assertEquals(0, field(current.getWindow().getDecorView(), current.getString(R.string.pin_current)).length());
        second.pause().stop().destroy();
    }
    @Test public void setupFinishingInBackgroundDoesNotLeaveAppUnlocked() {
        ActivityController<PinSettingsActivity> controller = Robolectric.buildActivity(PinSettingsActivity.class).setup();
        PinSettingsActivity activity = controller.get(); runWork();
        field(activity.getWindow().getDecorView(), activity.getString(R.string.pin_new)).setText("1234");
        field(activity.getWindow().getDecorView(), activity.getString(R.string.pin_confirm)).setText("1234");
        button(activity.getWindow().getDecorView(), activity.getString(R.string.pin_set)).performClick();
        controller.pause(); runWork();
        assertEquals(PinStore.State.ENABLED, store.state()); assertTrue(PinGuard.isLocked(activity));
        controller.stop().destroy();
    }
    @Test public void partialCreateFailureDoesNotLeaveGuardDisabled() {
        ActivityController<PinSettingsActivity> controller = Robolectric.buildActivity(PinSettingsActivity.class).setup();
        PinSettingsActivity activity = controller.get(); runWork();
        failCreate = true;
        field(activity.getWindow().getDecorView(), activity.getString(R.string.pin_new)).setText("1234");
        field(activity.getWindow().getDecorView(), activity.getString(R.string.pin_confirm)).setText("1234");
        button(activity.getWindow().getDecorView(), activity.getString(R.string.pin_set)).performClick();
        runWork();
        assertEquals(PinStore.State.ERROR, store.state()); assertTrue(PinGuard.isLocked(activity));
        controller.pause().stop().destroy();
    }
    private static EditText field(View root, String hint) { return find(root, EditText.class, hint, true); }
    private static Button button(View root, String value) { return find(root, Button.class, value, false); }
    private static TextView text(View root, String value) { return find(root, TextView.class, value, false); }
    @SuppressWarnings("unchecked")
    private static <T extends TextView> T find(View root, Class<T> type, String target, boolean hint) {
        if (type.isInstance(root)) {
            TextView value = (TextView) root; CharSequence current = hint ? value.getHint() : value.getText();
            if (current != null && target.contentEquals(current)) return (T) value;
        }
        if (root instanceof ViewGroup) {
            ViewGroup group = (ViewGroup) root;
            for (int i = 0; i < group.getChildCount(); i++) {
                T child = find(group.getChildAt(i), type, target, hint); if (child != null) return child;
            }
        }
        return null;
    }
}
