package com.vktea.pin;

import static org.junit.Assert.*;
import static org.robolectric.Shadows.shadowOf;

import android.app.Activity;
import android.content.ContentProvider;
import android.content.ContentValues;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.content.pm.ProviderInfo;
import android.database.Cursor;
import android.net.Uri;
import android.os.Bundle;
import android.os.Looper;
import android.os.ParcelFileDescriptor;

import androidx.activity.result.ActivityResultLauncher;
import androidx.media3.common.MediaItem;
import androidx.media3.common.util.UnstableApi;

import com.vktea.audio.AudioExportActivity;
import com.vktea.audio.AudioSources;
import com.vktea.auth.Session;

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
import org.robolectric.shadows.ShadowActivity;
import org.robolectric.shadows.ShadowContentResolver;

import java.io.File;
import java.io.FileNotFoundException;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.nio.file.Files;
import java.util.Collections;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

/** Fake local provider and synthetic account only. */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 28)
@LooperMode(LooperMode.Mode.PAUSED)
@androidx.annotation.OptIn(markerClass = UnstableApi.class)
public class PinAudioExportResultTest {
    private static final String AUTHORITY = "synthetic.pin.audio";
    private static final Uri SOURCE = Uri.parse("content://" + AUTHORITY + "/source");
    private static final Uri TARGET = Uri.parse("content://" + AUTHORITY + "/target");
    private static final byte[] CONTENT = new byte[]{1, 2, 3, 4};
    private ActivityController<TestExport> controller;
    private FakeProvider provider;
    private File source, target;

    public static class TestExport extends AudioExportActivity {
        boolean granted = true;
        @Override public int checkUriPermission(Uri uri, int pid, int uid, int modeFlags) {
            return granted ? PackageManager.PERMISSION_GRANTED : PackageManager.PERMISSION_DENIED;
        }
    }
    public static class FakeProvider extends ContentProvider {
        File source, target;
        final AtomicInteger opens = new AtomicInteger();
        @Override public boolean onCreate() { return true; }
        @Override public String getType(Uri uri) { return "audio/mpeg"; }
        @Override public Cursor query(Uri uri, String[] projection, String selection, String[] args, String order) { return null; }
        @Override public Uri insert(Uri uri, ContentValues values) { return null; }
        @Override public int update(Uri uri, ContentValues values, String selection, String[] args) { return 0; }
        @Override public int delete(Uri uri, String selection, String[] args) { return 0; }
        @Override public ParcelFileDescriptor openFile(Uri uri, String mode) throws FileNotFoundException {
            opens.incrementAndGet();
            File file = "source".equals(uri.getLastPathSegment()) ? source : target;
            return ParcelFileDescriptor.open(file, "r".equals(mode)
                    ? ParcelFileDescriptor.MODE_READ_ONLY : ParcelFileDescriptor.MODE_READ_WRITE);
        }
    }

    @Before public void setup() throws Exception {
        PinGuard.resetForTests();
        PinGuard.setStateReaderForTests(context -> PinStore.State.ENABLED);
        PinGuard.unlock();
        android.content.Context context = RuntimeEnvironment.getApplication();
        Session.save(context, "synthetic-token", "41");
        source = File.createTempFile("pin-audio-source", ".bin", context.getCacheDir());
        target = File.createTempFile("pin-audio-target", ".bin", context.getCacheDir());
        Files.write(source.toPath(), CONTENT);
        provider = new FakeProvider(); provider.source = source; provider.target = target;
        ProviderInfo info = new ProviderInfo(); info.authority = AUTHORITY; info.exported = false;
        provider.attachInfo(context, info);
        ShadowContentResolver.registerProviderInternal(AUTHORITY, provider);
        MediaItem item = new MediaItem.Builder().setMediaId("synthetic-pin-audio").setUri(SOURCE).build();
        Method remember = AudioSources.class.getDeclaredMethod("remember", java.util.List.class);
        remember.setAccessible(true); remember.invoke(null, Collections.singletonList(item));
        Bundle saved = new Bundle(); saved.putBoolean("picker_launched", true);
        saved.putLong("export_session_generation", Session.generation());
        Intent launch = new Intent(context, TestExport.class).putExtra("media_id", item.mediaId);
        controller = Robolectric.buildActivity(TestExport.class, launch).create(saved).start().resume();
    }
    @After public void cleanup() {
        if (controller != null) controller.close();
        PinGuard.resetForTests();
        if (source != null) source.delete(); if (target != null) target.delete();
    }

    @SuppressWarnings("unchecked")
    private void deliverLockedResult() throws Exception {
        Field field = AudioExportActivity.class.getDeclaredField("destination"); field.setAccessible(true);
        ActivityResultLauncher<Intent> launcher = (ActivityResultLauncher<Intent>) field.get(controller.get());
        launcher.launch(new Intent(Intent.ACTION_CREATE_DOCUMENT).setType("audio/mpeg"));
        ShadowActivity.IntentForResult request = shadowOf(controller.get()).getNextStartedActivityForResult();
        assertNotNull(request);
        PinGuard.screenOffForTests(controller.get());
        assertTrue(controller.get().getActivityResultRegistry().dispatchResult(request.requestCode,
                Activity.RESULT_OK, new Intent().setData(TARGET).addFlags(Intent.FLAG_GRANT_WRITE_URI_PERMISSION)));
        assertEquals("no source or destination is opened while locked", 0, provider.opens.get());
        assertEquals(0, target.length());
    }

    @Test public void resultWaitsForUnlockAndThenCopiesWhenGrantAndSessionRemainValid() throws Exception {
        deliverLockedResult();
        PinGuard.screenOnForTests(); assertTrue(PinGuard.unlock());
        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(5);
        while (target.length() != CONTENT.length && System.nanoTime() < deadline) {
            shadowOf(Looper.getMainLooper()).idle(); Thread.sleep(10);
        }
        assertArrayEquals(CONTENT, Files.readAllBytes(target.toPath()));
        assertTrue(provider.opens.get() >= 2);
    }

    @Test public void resultIsDiscardedWithoutAWriteIfGrantWasLost() throws Exception {
        deliverLockedResult(); controller.get().granted = false;
        PinGuard.screenOnForTests(); assertTrue(PinGuard.unlock());
        shadowOf(Looper.getMainLooper()).idle();
        assertEquals(0, provider.opens.get()); assertEquals(0, target.length());
        assertTrue(controller.get().isFinishing());
    }

    @Test public void resultIsDiscardedWithoutAWriteIfAccountChanged() throws Exception {
        deliverLockedResult();
        Session.save(controller.get(), "different-synthetic-token", "42");
        PinGuard.screenOnForTests(); assertTrue(PinGuard.unlock());
        shadowOf(Looper.getMainLooper()).idle();
        assertEquals(0, provider.opens.get()); assertEquals(0, target.length());
        assertTrue(controller.get().isFinishing());
    }
}
