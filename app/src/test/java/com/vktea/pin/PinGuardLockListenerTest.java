package com.vktea.pin;

import static org.junit.Assert.*;
import static org.robolectric.Shadows.shadowOf;

import android.content.Context;
import android.os.Looper;
import java.lang.reflect.Method;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.annotation.Config;
import org.robolectric.annotation.LooperMode;

@RunWith(RobolectricTestRunner.class)
@Config(sdk = 28)
@LooperMode(LooperMode.Mode.PAUSED)
public class PinGuardLockListenerTest {
    private Context context;
    @Before public void setup() {
        context = RuntimeEnvironment.getApplication();
        PinGuard.resetForTests();
        PinGuard.setStateReaderForTests(ignored -> PinStore.State.ENABLED);
        assertTrue(PinGuard.unlock());
    }
    @After public void cleanup() { PinGuard.resetForTests(); }

    @Test public void lockNotifiesOncePerTransitionAndUnsubscribeStopsNotifications() {
        AtomicInteger calls = new AtomicInteger();
        Runnable listener = () -> { assertSame(Looper.getMainLooper(), Looper.myLooper()); calls.incrementAndGet(); };
        PinGuard.addLockListener(listener);
        PinGuard.addLockListener(listener);
        PinGuard.screenOffForTests(context);
        PinGuard.screenOffForTests(context);
        assertEquals(1, calls.get());
        PinGuard.screenOnForTests(); assertTrue(PinGuard.unlock());
        PinGuard.screenOffForTests(context);
        assertEquals(2, calls.get());
        PinGuard.removeLockListener(listener);
        PinGuard.screenOnForTests(); assertTrue(PinGuard.unlock());
        PinGuard.screenOffForTests(context);
        assertEquals(2, calls.get());
    }

    @Test public void workerLockDispatchesOnMainAndRemovedRegistrationCannotHitNewRecording() throws Exception {
        AtomicInteger calls = new AtomicInteger();
        Runnable listener = () -> { assertSame(Looper.getMainLooper(), Looper.myLooper()); calls.incrementAndGet(); };
        PinGuard.addLockListener(listener);
        lockOnWorker();
        assertEquals(0, calls.get());
        PinGuard.removeLockListener(listener);
        // Same object re-registered is a new subscription, not a recipient of the old lock.
        PinGuard.addLockListener(listener);
        shadowOf(Looper.getMainLooper()).idle();
        assertEquals(0, calls.get());
        assertTrue(PinGuard.unlock());
        lockOnWorker();
        shadowOf(Looper.getMainLooper()).idle();
        assertEquals(1, calls.get());
        PinGuard.removeLockListener(listener);
    }

    @Test public void operationCheckRejectsLockAndUnlockDuringStateRead() {
        PinGuard.resetForTests();
        long oldEpoch = PinGuard.operationEpoch();
        PinGuard.setStateReaderForTests(ignored -> {
            try {
                Method lock = PinGuard.class.getDeclaredMethod("lockNow"); lock.setAccessible(true);
                lock.invoke(null);
            } catch (Exception failure) { throw new AssertionError(failure); }
            assertTrue(PinGuard.unlock());
            return PinStore.State.DISABLED;
        });
        assertFalse("an intervening lock must invalidate the old operation even after unlock",
                PinGuard.operationAllowed(context, oldEpoch));
        assertNotEquals(oldEpoch, PinGuard.operationEpoch());
    }

    private static void lockOnWorker() throws Exception {
        Method lock = PinGuard.class.getDeclaredMethod("lockNow"); lock.setAccessible(true);
        AtomicReference<Throwable> failure = new AtomicReference<>();
        Thread worker = new Thread(() -> { try { lock.invoke(null); } catch (Throwable error) { failure.set(error); } });
        worker.start(); worker.join(5000);
        assertFalse("worker did not finish", worker.isAlive());
        if (failure.get() != null) throw new AssertionError(failure.get());
    }
}
