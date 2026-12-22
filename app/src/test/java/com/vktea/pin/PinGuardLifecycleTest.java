package com.vktea.pin;

import static org.junit.Assert.*;
import static org.robolectric.Shadows.shadowOf;

import android.app.Activity;
import android.content.ClipData;
import android.content.Intent;
import android.net.Uri;
import android.view.WindowManager;

import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.Robolectric;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;

/** Local synthetic lifecycle and intent handoff; no VK session or network. */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 28)
public class PinGuardLifecycleTest {
    public static class RecreatingActivity extends Activity {
        @Override public boolean isChangingConfigurations() { return true; }
    }
    private Activity activity;
    @Before public void setup() {
        PinGuard.resetForTests();
        PinGuard.setStateReaderForTests(context -> PinStore.State.ENABLED);
        activity = Robolectric.buildActivity(Activity.class).create().get();
    }
    @After public void cleanup() { PinGuard.resetForTests(); activity.finish(); }

    @Test public void coldStartLocksAndProtectsRecents() {
        assertTrue(PinGuard.isLocked(activity));
        PinGuard.callbacksForTests().onActivityResumed(activity);
        assertTrue((activity.getWindow().getAttributes().flags & WindowManager.LayoutParams.FLAG_SECURE) != 0);
        assertEquals(PinActivity.class.getName(), shadowOf(activity).getNextStartedActivity().getComponent().getClassName());
    }

    @Test public void returningFromBackgroundRelocksButInternalTransitionDoesNot() {
        PinGuard.unlock();
        PinGuard.callbacksForTests().onActivityStarted(activity);
        Activity second = Robolectric.buildActivity(Activity.class).create().get();
        PinGuard.callbacksForTests().onActivityStarted(second);
        PinGuard.callbacksForTests().onActivityStopped(activity);
        assertFalse(PinGuard.isLocked(activity));
        PinGuard.callbacksForTests().onActivityStopped(second);
        assertTrue(PinGuard.isLocked(second));
        assertTrue(PinGuard.rejectResultIfLocked(second));
        second.finish();
    }

    @Test public void backgroundPinCreationFailsClosed() {
        PinGuard.unlock();
        PinGuard.onPinEnabled(false);
        assertTrue(PinGuard.isLocked(activity));
        PinGuard.onPinEnabled(true);
        assertFalse(PinGuard.isLocked(activity));
    }

    @Test public void externalShareIsDeferredAndKeepsUriGrant() {
        Uri uri = Uri.parse("content://synthetic.test/image/1");
        Intent original = new Intent(Intent.ACTION_SEND).setType("image/png")
                .putExtra(Intent.EXTRA_STREAM, uri).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
        original.setClipData(ClipData.newRawUri("image", uri));
        assertTrue(PinGuard.interceptExternal(activity, original));
        Intent prompt = shadowOf(activity).getNextStartedActivity();
        assertEquals(uri, prompt.getClipData().getItemAt(0).getUri());
        assertNotEquals(0, prompt.getFlags() & Intent.FLAG_GRANT_READ_URI_PERMISSION);
        PinGuard.unlock();
        PinGuard.resumePending(activity, prompt);
        Intent forwarded = shadowOf(activity).getNextStartedActivity();
        assertEquals(Intent.ACTION_SEND, forwarded.getAction());
        assertEquals(uri, forwarded.getClipData().getItemAt(0).getUri());
        assertEquals(activity.getClass().getName(), forwarded.getComponent().getClassName());
    }

    @Test public void unreadablePinStateFailsClosed() {
        PinGuard.setStateReaderForTests(context -> PinStore.State.ERROR);
        assertTrue(PinGuard.isLocked(activity));
        PinGuard.setStateReaderForTests(context -> PinStore.State.DISABLED);
        assertFalse(PinGuard.isLocked(activity));
    }

    @Test public void screenOffRelocksEvenWhenActivityRemainsStartedAndInvalidatesWorkers() {
        PinGuard.unlock();
        long epoch = PinGuard.operationEpoch();
        PinGuard.screenOffForTests(activity);
        assertTrue(PinGuard.isLocked(activity));
        assertFalse(PinGuard.unlock());
        PinGuard.screenOnForTests();
        assertTrue(PinGuard.unlock());
        assertFalse(PinGuard.operationAllowed(activity, epoch));
    }

    @Test public void pendingCreationRemainsProtectedAcrossNewActivityAndBackground() {
        PinGuard.setStateReaderForTests(context -> PinStore.State.DISABLED);
        PinGuard.callbacksForTests().onActivityResumed(activity);
        PinGuard.beginPinCreation();
        PinGuard.callbacksForTests().onActivityStarted(activity);
        Activity second = Robolectric.buildActivity(Activity.class).create().get();
        PinGuard.callbacksForTests().onActivityCreated(second, null);
        PinGuard.callbacksForTests().onActivityStopped(activity);
        assertTrue(PinGuard.isLocked(second));
        PinGuard.onPinEnabled(false);
        assertTrue(PinGuard.isLocked(second));
        second.finish();
    }

    @Test public void newlyUnreadableStoreInvalidatesPreviouslyStartedOperations() {
        PinGuard.unlock();
        long epoch = PinGuard.operationEpoch();
        PinGuard.setStateReaderForTests(context -> PinStore.State.ERROR);
        PinGuard.callbacksForTests().onActivityCreated(activity, null);
        assertTrue(PinGuard.isLocked(activity));
        PinGuard.unlock();
        assertFalse(PinGuard.operationAllowed(activity, epoch));
    }

    @Test public void lastStoppedActivityRelocksImmediatelyEvenDuringRecreation() {
        Activity rotating = Robolectric.buildActivity(RecreatingActivity.class).create().get();
        PinGuard.unlock();
        PinGuard.callbacksForTests().onActivityStarted(rotating);
        PinGuard.callbacksForTests().onActivityStopped(rotating);
        assertTrue(PinGuard.isLocked(rotating));
        rotating.finish();
    }
}
