package com.vktea.pin;

import static org.junit.Assert.*;
import static org.robolectric.Shadows.shadowOf;

import android.app.Activity;
import android.content.Intent;
import android.net.Uri;
import android.os.Looper;
import android.widget.Button;
import androidx.activity.result.ActivityResult;
import androidx.appcompat.app.AlertDialog;
import androidx.lifecycle.ViewModelProvider;
import com.vktea.R;
import com.vktea.auth.Session;
import com.vktea.photos.PhotoActionsViewModel;
import com.vktea.photos.PhotosAlbumActionsUiTest;
import com.vktea.photos.PhotosFragment;
import java.io.File;
import java.lang.reflect.Constructor;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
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
import org.robolectric.shadows.ShadowDialog;

/** Picker and crop results are synthetic; no provider data or VK network is accessed. */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 28)
@LooperMode(LooperMode.Mode.PAUSED)
public class PinAlbumPhotoResultTest {
    private ActivityController<PhotosAlbumActionsUiTest.Host> controller;
    private PhotosAlbumActionsUiTest.Host host;
    private PhotosFragment fragment;
    private PhotoActionsViewModel actions;

    @Before public void setup() throws Exception {
        PinGuard.resetForTests();
        PinGuard.setStateReaderForTests(context -> PinStore.State.ENABLED);
        PinGuard.unlock();
        Session.save(RuntimeEnvironment.getApplication(), "synthetic-token", "42");
        shadowOf(Looper.getMainLooper()).idle();
        controller = Robolectric.buildActivity(PhotosAlbumActionsUiTest.Host.class).setup().visible();
        host = controller.get();
        fragment = (PhotosFragment) host.getSupportFragmentManager().findFragmentById(R.id.content);
        actions = new ViewModelProvider(fragment).get(PhotoActionsViewModel.class);
        Class<?> albumClass = Class.forName("com.vktea.photos.PhotosModels$AlbumEntry");
        Constructor<?> ctor = albumClass.getDeclaredConstructor(long.class, String.class, int.class,
                String.class, long.class, String.class, boolean.class, boolean.class);
        ctor.setAccessible(true);
        Object album = ctor.newInstance(9L, "Synthetic", 0, "", 42L, "", true, true);
        set(PhotosFragment.class, fragment, "openAlbum", album);
        set(PhotoActionsViewModel.class, actions, "pickerSession", Session.generation());
        set(PhotoActionsViewModel.class, actions, "pickerAlbum", 9L);
        set(PhotoActionsViewModel.class, actions, "pickerOwner", 42L);
        set(PhotoActionsViewModel.class, actions, "pickerTitle", "Synthetic");
        while (shadowOf(host).getNextStartedActivity() != null) { }
    }

    @After public void cleanup() {
        if (controller != null) controller.close();
        Session.clear(RuntimeEnvironment.getApplication());
        shadowOf(Looper.getMainLooper()).idle();
        PinGuard.resetForTests();
    }

    @Test public void pickerResultWhileLockedCannotLaunchEditorOrRetainUri() throws Exception {
        PinGuard.screenOffForTests(host);
        invoke("onPhotoPicked", Uri.class, Uri.parse("content://synthetic.provider/private"));
        assertNull(shadowOf(host).getNextStartedActivity());
        assertNull(get(PhotoActionsViewModel.class, actions, "pickerUri"));
        assertEquals(-1L, get(PhotoActionsViewModel.class, actions, "pickerSession"));
    }

    @Test public void editorResultWhileLockedDeletesOnlyKnownTemporaryCopy() throws Exception {
        Uri original = Uri.parse("content://synthetic.provider/original");
        set(PhotoActionsViewModel.class, actions, "pickerUri", original);
        File edited = editFile();
        PinGuard.screenOffForTests(host);
        invoke("onPhotoEdited", ActivityResult.class,
                new ActivityResult(Activity.RESULT_OK, new Intent().setData(editUri(edited))));
        assertFalse("Private editor output is discarded", edited.exists());
        assertNull(get(PhotoActionsViewModel.class, actions, "pendingUri"));
        assertNull(get(PhotoActionsViewModel.class, actions, "pickerUri"));
    }

    @Test public void selectedOriginalIsNeverDeletedEvenWhenItLooksLikeAnEditorFile() throws Exception {
        File original = editFile();
        try {
            Uri uri = editUri(original);
            set(PhotoActionsViewModel.class, actions, "pickerUri", uri);
            PinGuard.screenOffForTests(host);
            invoke("onPhotoEdited", ActivityResult.class,
                    new ActivityResult(Activity.RESULT_OK, new Intent().setData(uri).putExtra("original", true)));
            assertTrue("The selected source must remain untouched", original.exists());
            assertNull(get(PhotoActionsViewModel.class, actions, "pendingUri"));
        } finally { original.delete(); }
    }

    @Test public void unknownOriginalIsNotDeletedWhenEditorResultArrivesAfterLock() throws Exception {
        File candidate = editFile();
        try {
            set(PhotoActionsViewModel.class, actions, "pickerUri", null);
            PinGuard.screenOffForTests(host);
            invoke("onPhotoEdited", ActivityResult.class,
                    new ActivityResult(Activity.RESULT_OK, new Intent().setData(editUri(candidate))));
            assertTrue("Without the original URI, ownership of the source cannot be excluded", candidate.exists());
            assertNull(get(PhotoActionsViewModel.class, actions, "pendingUri"));
        } finally { candidate.delete(); }
    }

    @Test public void lockDismissesExistingUploadConfirmationAndDiscardsPrivateEdit() throws Exception {
        File edited = editFile();
        set(PhotoActionsViewModel.class, actions, "pendingUri", editUri(edited));
        set(PhotoActionsViewModel.class, actions, "pendingOwned", true);
        set(PhotoActionsViewModel.class, actions, "pendingSession", Session.generation());
        set(PhotoActionsViewModel.class, actions, "pendingAlbum", 9L);
        set(PhotoActionsViewModel.class, actions, "pendingOwner", 42L);
        set(PhotoActionsViewModel.class, actions, "pendingTitle", "Synthetic");
        Method open = PhotosFragment.class.getDeclaredMethod("showUploadConfirmation");
        open.setAccessible(true); open.invoke(fragment);
        AlertDialog confirm = (AlertDialog) ShadowDialog.getLatestDialog();
        assertTrue(confirm.isShowing());
        Button stale = confirm.getButton(AlertDialog.BUTTON_POSITIVE);
        PinGuard.screenOffForTests(host);
        shadowOf(Looper.getMainLooper()).idle();
        assertFalse(confirm.isShowing());
        assertFalse(edited.exists());
        stale.performClick();
        assertNull(get(PhotoActionsViewModel.class, actions, "pendingUri"));
        androidx.lifecycle.MutableLiveData<?> busy = (androidx.lifecycle.MutableLiveData<?>)
                get(PhotoActionsViewModel.class, actions, "busy");
        assertEquals(Boolean.FALSE, busy.getValue());
    }

    private File editFile() throws Exception {
        File directory = new File(RuntimeEnvironment.getApplication().getCacheDir(), "album_photo_edits");
        assertTrue(directory.isDirectory() || directory.mkdirs());
        return File.createTempFile("edit-output-", ".png", directory);
    }
    private Uri editUri(File file) {
        return new Uri.Builder().scheme("content")
                .authority(RuntimeEnvironment.getApplication().getPackageName() + ".photo-edit-files")
                .appendPath("album_photo_edits").appendPath(file.getName()).build();
    }
    private void invoke(String name, Class<?> parameter, Object value) throws Exception {
        Method method = PhotosFragment.class.getDeclaredMethod(name, parameter);
        method.setAccessible(true); method.invoke(fragment, value);
    }
    private static void set(Class<?> type, Object target, String name, Object value) throws Exception {
        Field field = type.getDeclaredField(name); field.setAccessible(true); field.set(target, value);
    }
    private static Object get(Class<?> type, Object target, String name) throws Exception {
        Field field = type.getDeclaredField(name); field.setAccessible(true); return field.get(target);
    }
}
