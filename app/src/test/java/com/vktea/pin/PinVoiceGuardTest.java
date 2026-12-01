package com.vktea.pin;

import static org.junit.Assert.*;
import static org.robolectric.Shadows.shadowOf;

import android.Manifest;
import androidx.appcompat.app.AppCompatActivity;
import com.vktea.msg.VoiceMessageRecorder;
import java.io.File;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.util.concurrent.atomic.AtomicReference;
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

@RunWith(RobolectricTestRunner.class)
@Config(sdk = 29)
@LooperMode(LooperMode.Mode.PAUSED)
public class PinVoiceGuardTest {
    @Before public void setup() {
        RuntimeEnvironment.getApplication();
        PinGuard.resetForTests();
        PinGuard.setStateReaderForTests(context -> PinStore.State.ENABLED);
        PinGuard.unlock();
        shadowOf(RuntimeEnvironment.getApplication()).grantPermissions(Manifest.permission.RECORD_AUDIO);
    }
    @After public void cleanup() throws Exception {
        setHook("beforeSubscribeForTests", null);
        setHook("afterRecorderStartForTests", null);
        PinGuard.resetForTests();
    }

    @Test public void screenOffStopsMicrophoneAndDeletesRecordingWithoutActivityStopping() throws Exception {
        try (ActivityController<AppCompatActivity> controller = Robolectric.buildActivity(AppCompatActivity.class).create()) {
            AppCompatActivity activity = controller.get();
            VoiceMessageRecorder recorder = new VoiceMessageRecorder(activity, 2, null);
            controller.start().resume();
            recorder.start();
            assertNotNull(field(recorder, "recorder"));
            File temp = (File) field(recorder, "file");
            assertNotNull(temp); assertTrue(temp.exists());
            PinGuard.screenOffForTests(activity); // no Activity.onStop was dispatched
            assertNull(field(recorder, "recorder"));
            assertFalse(temp.exists());
            assertNull(field(recorder, "dialog"));
            assertFalse((Boolean) field(recorder, "guardSubscribed"));
            recorder.close();
        }
    }

    @Test public void lockBetweenEpochAndSubscriptionCannotStartRecorder() throws Exception {
        try (ActivityController<AppCompatActivity> controller = Robolectric.buildActivity(AppCompatActivity.class).create()) {
            AppCompatActivity activity = controller.get();
            VoiceMessageRecorder recorder = new VoiceMessageRecorder(activity, 2, null);
            controller.start().resume();
            setHook("beforeSubscribeForTests", (Runnable) PinVoiceGuardTest::lockOnWorker);
            recorder.start();
            assertNull(field(recorder, "recorder"));
            assertNull(field(recorder, "file"));
            assertNull(field(recorder, "dialog"));
            assertFalse((Boolean) field(recorder, "guardSubscribed"));
            shadowOf(android.os.Looper.getMainLooper()).idle();
            recorder.close();
        }
    }

    @Test public void lockImmediatelyAfterRecorderStartDeletesFileAndCannotOpenPreview() throws Exception {
        try (ActivityController<AppCompatActivity> controller = Robolectric.buildActivity(AppCompatActivity.class).create()) {
            AppCompatActivity activity = controller.get();
            VoiceMessageRecorder recorder = new VoiceMessageRecorder(activity, 2, null);
            controller.start().resume();
            AtomicReference<File> staged = new AtomicReference<>();
            setHook("afterRecorderStartForTests", (Runnable) () -> {
                try { staged.set((File) field(recorder, "file")); }
                catch (Exception e) { throw new AssertionError(e); }
                lockOnWorker();
            });
            recorder.start();
            assertNotNull(staged.get());
            assertFalse(staged.get().exists());
            assertNull(field(recorder, "recorder"));
            assertNull(field(recorder, "dialog"));
            shadowOf(android.os.Looper.getMainLooper()).idle();
            assertNull(field(recorder, "dialog"));
            recorder.close();
        }
    }

    private static void lockOnWorker() {
        AtomicReference<Throwable> error = new AtomicReference<>();
        Thread worker = new Thread(() -> {
            try { Method lock = PinGuard.class.getDeclaredMethod("lockNow"); lock.setAccessible(true); lock.invoke(null); }
            catch (Throwable failure) { error.set(failure); }
        });
        worker.start();
        try { worker.join(5000); } catch (InterruptedException failure) { throw new AssertionError(failure); }
        if (worker.isAlive() || error.get() != null) throw new AssertionError(error.get());
    }
    private static void setHook(String name, Runnable hook) throws Exception {
        Field field = VoiceMessageRecorder.class.getDeclaredField(name); field.setAccessible(true); field.set(null, hook);
    }
    private static Object field(Object target, String name) throws Exception {
        Field field = target.getClass().getDeclaredField(name); field.setAccessible(true); return field.get(target);
    }
}
