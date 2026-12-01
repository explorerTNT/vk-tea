package com.vktea.pin;

import static org.junit.Assert.*;

import android.content.Intent;
import android.content.pm.PackageManager;
import android.net.Uri;
import androidx.media3.common.util.UnstableApi;
import com.vktea.auth.Session;
import com.vktea.feed.NewPostActivity;
import com.vktea.feed.PhotoViewerActivity;
import com.vktea.feed.PhotoViewerActivityTest;
import java.io.File;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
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

/** Local deferred results only; the viewer uses its existing inert image adapter. */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 28)
@LooperMode(LooperMode.Mode.PAUSED)
@androidx.annotation.OptIn(markerClass = UnstableApi.class)
public class PinDeferredPhotoResultTest {
    private static final Uri IMAGE = Uri.parse("content://synthetic.pin.photo/image");
    private ActivityController<?> controller;

    public static class TestPost extends NewPostActivity {
        boolean granted = true;
        @Override public int checkUriPermission(Uri uri, int pid, int uid, int flags) {
            return granted ? PackageManager.PERMISSION_GRANTED : PackageManager.PERMISSION_DENIED;
        }
    }
    public static class TestViewer extends PhotoViewerActivityTest.OfflineViewer {
        boolean granted;
        @Override public int checkUriPermission(Uri uri, int pid, int uid, int flags) {
            return granted ? PackageManager.PERMISSION_GRANTED : PackageManager.PERMISSION_DENIED;
        }
    }

    @Before public void setup() {
        PinGuard.resetForTests();
        PinGuard.setStateReaderForTests(context -> PinStore.State.ENABLED);
        PinGuard.unlock();
        Session.save(RuntimeEnvironment.getApplication(), "synthetic-token", "41");
    }
    @After public void cleanup() { if (controller != null) controller.close(); PinGuard.resetForTests(); }

    @Test public void photoSelectionIsNotAppliedUntilUnlockAndGrantIsRechecked() throws Exception {
        TestPost post = openPost();
        set(NewPostActivity.class, post, "pickerSession", Session.generation());
        set(NewPostActivity.class, post, "deferredPhotoResult", new Intent().setData(IMAGE));
        PinGuard.screenOffForTests(post);
        invoke(NewPostActivity.class, post, "resumeDeferredPhotoResult");
        assertTrue(photos(post).isEmpty());
        assertNotNull(get(NewPostActivity.class, post, "deferredPhotoResult"));
        PinGuard.screenOnForTests(); PinGuard.unlock();
        invoke(NewPostActivity.class, post, "resumeDeferredPhotoResult");
        assertEquals(Collections.singletonList(IMAGE), photos(post));
    }

    @Test public void photoSelectionIsDiscardedWhenPermissionOrSessionChanges() throws Exception {
        TestPost post = openPost();
        set(NewPostActivity.class, post, "pickerSession", Session.generation());
        set(NewPostActivity.class, post, "deferredPhotoResult", new Intent().setData(IMAGE));
        post.granted = false;
        invoke(NewPostActivity.class, post, "resumeDeferredPhotoResult");
        assertTrue(photos(post).isEmpty());
        assertNull(get(NewPostActivity.class, post, "deferredPhotoResult"));
        post.granted = true;
        set(NewPostActivity.class, post, "deferredPhotoResult", new Intent().setData(IMAGE));
        Session.save(post, "other-synthetic-token", "42");
        invoke(NewPostActivity.class, post, "resumeDeferredPhotoResult");
        assertTrue(photos(post).isEmpty());
    }

    @Test public void photoExportDoesNotConsumeStagedDataWhileLockedAndDeletesItIfGrantIsLost() throws Exception {
        Intent launch = new Intent(RuntimeEnvironment.getApplication(), TestViewer.class)
                .putStringArrayListExtra("photos", new ArrayList<>(Collections.singletonList("synthetic")));
        ActivityController<TestViewer> viewerController = Robolectric.buildActivity(TestViewer.class, launch).setup();
        controller = viewerController;
        TestViewer viewer = viewerController.get();
        File staged = File.createTempFile("pin-staged-photo", ".png", viewer.getCacheDir());
        Files.write(staged.toPath(), new byte[]{1, 2, 3});
        // Android file URIs use Unix paths. On Windows Robolectric, /C:/... is
        // not interpreted as C:\\... by java.io.File; use a rooted path on the
        // current drive so the production cleanup resolves the actual fixture.
        String path = staged.getAbsolutePath().replace('\\', '/');
        if (File.separatorChar == '\\' && path.length() > 2 && path.charAt(1) == ':') path = path.substring(2);
        String stagedUri = Uri.parse("file:" + path).toString();
        assertEquals(staged.getCanonicalFile(), new File(Uri.parse(stagedUri).getPath()).getCanonicalFile());
        set(PhotoViewerActivity.class, viewer, "pendingDocument", stagedUri);
        set(PhotoViewerActivity.class, viewer, "deferredDocument", IMAGE);
        set(PhotoViewerActivity.class, viewer, "documentSession", Session.generation());
        PinGuard.screenOffForTests(viewer);
        invoke(PhotoViewerActivity.class, viewer, "resumeDeferredDocument");
        assertTrue(staged.exists());
        assertNotNull(get(PhotoViewerActivity.class, viewer, "deferredDocument"));
        PinGuard.screenOnForTests(); PinGuard.unlock();
        invoke(PhotoViewerActivity.class, viewer, "resumeDeferredDocument");
        assertNull(get(PhotoViewerActivity.class, viewer, "deferredDocument"));
        assertNull(get(PhotoViewerActivity.class, viewer, "pendingDocument"));
        assertFalse(staged.exists());
    }

    private TestPost openPost() {
        ActivityController<TestPost> c = Robolectric.buildActivity(TestPost.class).setup(); controller = c; return c.get();
    }
    @SuppressWarnings("unchecked") private static List<Uri> photos(TestPost post) throws Exception {
        return (List<Uri>) get(NewPostActivity.class, post, "photos");
    }
    private static Object get(Class<?> type, Object target, String name) throws Exception {
        Field field = type.getDeclaredField(name); field.setAccessible(true); return field.get(target);
    }
    private static void set(Class<?> type, Object target, String name, Object value) throws Exception {
        Field field = type.getDeclaredField(name); field.setAccessible(true); field.set(target, value);
    }
    private static void invoke(Class<?> type, Object target, String name) throws Exception {
        Method method = type.getDeclaredMethod(name); method.setAccessible(true); method.invoke(target);
    }
}
