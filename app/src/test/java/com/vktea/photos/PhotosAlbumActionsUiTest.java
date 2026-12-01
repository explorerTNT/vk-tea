package com.vktea.photos;

import static org.junit.Assert.*;
import static org.robolectric.Shadows.shadowOf;

import android.app.Dialog;
import android.app.Activity;
import android.content.Intent;
import android.net.Uri;
import android.os.Bundle;
import android.os.Looper;
import android.view.View;
import android.widget.FrameLayout;

import androidx.appcompat.app.AlertDialog;
import androidx.appcompat.app.AppCompatActivity;
import androidx.activity.result.ActivityResult;
import androidx.lifecycle.ViewModelProvider;
import androidx.recyclerview.widget.RecyclerView;

import com.google.android.material.tabs.TabLayout;
import com.vktea.R;
import com.vktea.api.VKApi;
import com.vktea.auth.Session;

import org.json.JSONArray;
import org.json.JSONObject;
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

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;
import java.io.File;
import java.io.FileOutputStream;

/** Offline UI checks: never dispatch a real VK request. */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 28)
@LooperMode(LooperMode.Mode.PAUSED)
public class PhotosAlbumActionsUiTest {
    private ActivityController<Host> controller;
    private OfflinePhotos fragment;
    private final AtomicInteger writes = new AtomicInteger();
    private PhotoAlbumMutations.Transport originalTransport;

    @Before public void setup() {
        Session.save(RuntimeEnvironment.getApplication(), "synthetic-token", "42");
        shadowOf(Looper.getMainLooper()).idle();
        originalTransport = PhotoAlbumMutations.transport;
        PhotoAlbumMutations.transport = (context, method, params, callback, guard) -> writes.incrementAndGet();
        controller = Robolectric.buildActivity(Host.class).setup().visible();
        fragment = controller.get().fragment;
    }

    @After public void cleanup() {
        controller.close();
        PhotoAlbumMutations.transport = originalTransport;
        Session.clear(RuntimeEnvironment.getApplication());
        shadowOf(Looper.getMainLooper()).idle();
    }

    @Test public void ownedWritableAlbumExposesUploadEditAndDelete() throws Exception {
        openAlbum(9, 42, true);
        assertTrue(available(R.id.photos_upload));
        assertTrue(available(R.id.photos_edit_album));
        assertTrue(available(R.id.photos_delete_album));
    }

    @Test public void unknownUploadPermissionAndForeignOrSystemAlbumsAreNotWritable() throws Exception {
        openAlbum(9, 42, null);
        assertFalse(available(R.id.photos_upload));
        goBack();
        openAlbum(-6, 42, true);
        assertFalse(available(R.id.photos_upload));
        assertFalse(available(R.id.photos_edit_album));
        assertFalse(available(R.id.photos_delete_album));
        goBack();
        openAlbum(11, 77, true);
        assertFalse(available(R.id.photos_upload));
        assertFalse(available(R.id.photos_edit_album));
        assertFalse(available(R.id.photos_delete_album));
        assertEquals(0, writes.get());
    }

    @Test public void cancellingDeletionNeverDispatchesMutation() throws Exception {
        openAlbum(9, 42, true);
        view(R.id.photos_delete_album).performClick();
        Dialog dialog = ShadowDialog.getLatestDialog();
        assertTrue(dialog instanceof AlertDialog);
        assertTrue(dialog.isShowing());
        ((AlertDialog) dialog).getButton(AlertDialog.BUTTON_NEGATIVE).performClick();
        shadowOf(Looper.getMainLooper()).idle();
        assertEquals(0, writes.get());
    }

    @Test public void accountChangeBeforeConfirmOrPickerDoesNotSendOldAlbumAction() throws Exception {
        openAlbum(9, 42, true);
        view(R.id.photos_delete_album).performClick();
        AlertDialog confirm = (AlertDialog) ShadowDialog.getLatestDialog();
        assertTrue(confirm.isShowing());
        Session.save(RuntimeEnvironment.getApplication(), "synthetic-token-b", "84");
        // Simulate a tap before the queued session listener runs.
        confirm.getButton(AlertDialog.BUTTON_POSITIVE).performClick();
        view(R.id.photos_upload).performClick();
        shadowOf(Looper.getMainLooper()).idle();
        assertEquals(0, writes.get());
        assertNull(shadowOf(controller.get()).getNextStartedActivity());
    }

    @Test public void pickerTargetSurvivesRotationAndOldAccountCannotConfirmUpload() throws Exception {
        openAlbum(9, 42, true);
        view(R.id.photos_upload).performClick();
        PhotoActionsViewModel before = new ViewModelProvider(fragment).get(PhotoActionsViewModel.class);
        long session = Session.generation();
        assertEquals(9, before.pickerAlbum);
        assertEquals(42, before.pickerOwner);
        assertEquals(session, before.pickerSession);

        // The system picker is still open while Android recreates the host.
        controller.recreate();
        fragment = controller.get().fragment;
        PhotoActionsViewModel restored = new ViewModelProvider(fragment).get(PhotoActionsViewModel.class);
        assertSame(before, restored);
        assertEquals(9, restored.pickerAlbum);
        assertEquals(42, restored.pickerOwner);
        assertEquals(session, restored.pickerSession);
        assertNotNull(restored.currentAlbum);
        assertEquals(9, restored.currentAlbum.id);

        deliverPickedUri(Uri.parse("content://synthetic.example/photo"));
        Intent launched = shadowOf(controller.get()).getNextStartedActivity();
        // Consume picker launch and identify the following app-owned editor.
        if (launched != null && launched.getComponent() == null)
            launched = shadowOf(controller.get()).getNextStartedActivity();
        assertNotNull(launched);
        assertNotNull(launched.getComponent());
        assertEquals(PhotoCropActivity.class.getName(), launched.getComponent().getClassName());
        // The editor is now open; recreating the host must retain the same target.
        controller.recreate();
        fragment = controller.get().fragment;
        assertSame(restored, new ViewModelProvider(fragment).get(PhotoActionsViewModel.class));
        File edited = createEditedFile();
        deliverEditedUri(Activity.RESULT_OK, editedUri(edited));
        Dialog dialog = ShadowDialog.getLatestDialog();
        assertTrue(dialog instanceof AlertDialog);
        assertTrue(dialog.isShowing());
        assertEquals(-1, restored.pickerSession);
        Session.save(RuntimeEnvironment.getApplication(), "synthetic-token-b", "84");
        // The old dialog may still be on screen before the session listener runs.
        ((AlertDialog) dialog).getButton(AlertDialog.BUTTON_POSITIVE).performClick();
        assertFalse("A stale confirmation must not start an upload", restored.isBusy());
        shadowOf(Looper.getMainLooper()).idle();
        assertEquals(0, writes.get());
        assertFalse("A stale edited file must be cleaned", edited.exists());
    }

    @Test public void pickerResultAfterAccountChangeDoesNotOpenUploadConfirmation() throws Exception {
        openAlbum(9, 42, true);
        view(R.id.photos_upload).performClick();
        PhotoActionsViewModel actions = new ViewModelProvider(fragment).get(PhotoActionsViewModel.class);
        Dialog previous = ShadowDialog.getLatestDialog();
        Session.save(RuntimeEnvironment.getApplication(), "synthetic-token-b", "84");
        deliverPickedUri(Uri.parse("content://synthetic.example/photo"));
        assertSame(previous, ShadowDialog.getLatestDialog());
        assertEquals(-1, actions.pickerSession);
        assertFalse(actions.isBusy());
        shadowOf(Looper.getMainLooper()).idle();
        assertEquals(0, writes.get());
    }

    private void deliverPickedUri(Uri uri) throws Exception {
        java.lang.reflect.Method method = PhotosFragment.class.getDeclaredMethod("onPhotoPicked", Uri.class);
        method.setAccessible(true);
        method.invoke(fragment, uri);
    }

    @Test public void cancellingUploadConfirmationRemovesOnlyEditedFile() throws Exception {
        openAlbum(9, 42, true);
        view(R.id.photos_upload).performClick();
        deliverPickedUri(Uri.parse("content://synthetic.example/photo"));
        File edited = createEditedFile();
        File untouched = File.createTempFile("original", ".jpg", RuntimeEnvironment.getApplication().getCacheDir());
        try {
            deliverEditedUri(Activity.RESULT_OK, editedUri(edited));
            AlertDialog dialog = (AlertDialog) ShadowDialog.getLatestDialog();
            assertTrue(dialog.isShowing());
            dialog.getButton(AlertDialog.BUTTON_NEGATIVE).performClick();
            shadowOf(Looper.getMainLooper()).idle();
            assertFalse(edited.exists());
            assertTrue(untouched.exists());
            assertFalse(new ViewModelProvider(fragment).get(PhotoActionsViewModel.class).isBusy());
            assertEquals(0, writes.get());
        } finally { untouched.delete(); }
    }

    @Test public void editorCancelledDoesNotStartUpload() throws Exception {
        openAlbum(9, 42, true);
        view(R.id.photos_upload).performClick();
        deliverPickedUri(Uri.parse("content://synthetic.example/photo"));
        deliverEditedUri(Activity.RESULT_CANCELED, null);
        assertFalse(new ViewModelProvider(fragment).get(PhotoActionsViewModel.class).isBusy());
        assertEquals(0, writes.get());
    }

    @Test public void confirmationSurvivesRotationWithoutDeletingEditedFile() throws Exception {
        openAlbum(9, 42, true);
        view(R.id.photos_upload).performClick();
        deliverPickedUri(Uri.parse("content://synthetic.example/photo"));
        File edited = createEditedFile();
        deliverEditedUri(Activity.RESULT_OK, editedUri(edited));
        assertTrue(((AlertDialog) ShadowDialog.getLatestDialog()).isShowing());
        controller.recreate();
        fragment = controller.get().fragment;
        PhotoActionsViewModel restored = new ViewModelProvider(fragment).get(PhotoActionsViewModel.class);
        assertNotNull(restored.pendingUri);
        assertTrue("Recreation must retain the edit while confirmation is open", edited.exists());
        AlertDialog confirm = (AlertDialog) ShadowDialog.getLatestDialog();
        assertTrue(confirm.isShowing());
        confirm.getButton(AlertDialog.BUTTON_NEGATIVE).performClick();
        shadowOf(Looper.getMainLooper()).idle();
        assertFalse(edited.exists());
        assertFalse(restored.isBusy());
    }

    @Test public void unexpectedEditorResultCannotRemoveAnotherCachedPhoto() throws Exception {
        openAlbum(9, 42, true);
        view(R.id.photos_upload).performClick();
        deliverPickedUri(Uri.parse("content://synthetic.example/photo"));
        File directory = new File(RuntimeEnvironment.getApplication().getCacheDir(), "photo-share");
        assertTrue(directory.isDirectory() || directory.mkdirs());
        File other = File.createTempFile("other-photo-", ".png", directory);
        try {
            Dialog previous = ShadowDialog.getLatestDialog();
            deliverEditedUri(Activity.RESULT_OK, editedUri(other));
            shadowOf(Looper.getMainLooper()).idle();
            assertTrue("Only editor-owned files may be deleted", other.exists());
            assertSame("Foreign output must not open confirmation", previous, ShadowDialog.getLatestDialog());
            assertFalse(new ViewModelProvider(fragment).get(PhotoActionsViewModel.class).isBusy());
        } finally { other.delete(); }
    }

    @Test public void originalCanBeConfirmedAndCancellingLeavesItUntouched() throws Exception {
        openAlbum(9, 42, true);
        File directory = new File(RuntimeEnvironment.getApplication().getCacheDir(), "photo-share");
        assertTrue(directory.isDirectory() || directory.mkdirs());
        File original = File.createTempFile("original-", ".gif", directory);
        try {
            Uri uri = editedUri(original);
            view(R.id.photos_upload).performClick();
            deliverPickedUri(uri);
            deliverEditedResult(Activity.RESULT_OK, new Intent().setData(uri).putExtra("original", true));
            AlertDialog dialog = (AlertDialog) ShadowDialog.getLatestDialog();
            assertTrue(dialog.isShowing());
            dialog.getButton(AlertDialog.BUTTON_NEGATIVE).performClick();
            shadowOf(Looper.getMainLooper()).idle();
            assertTrue("Cancelling must never delete the original", original.exists());
            assertFalse(new ViewModelProvider(fragment).get(PhotoActionsViewModel.class).isBusy());
        } finally { original.delete(); }
    }

    @Test public void claimedOriginalMustMatchSelectedUri() throws Exception {
        openAlbum(9, 42, true);
        File directory = new File(RuntimeEnvironment.getApplication().getCacheDir(), "photo-share");
        assertTrue(directory.isDirectory() || directory.mkdirs());
        File selected = File.createTempFile("selected-", ".gif", directory);
        File other = File.createTempFile("other-", ".gif", directory);
        try {
            view(R.id.photos_upload).performClick();
            deliverPickedUri(editedUri(selected));
            Dialog previous = ShadowDialog.getLatestDialog();
            deliverEditedResult(Activity.RESULT_OK, new Intent().setData(editedUri(other)).putExtra("original", true));
            shadowOf(Looper.getMainLooper()).idle();
            assertSame("Another URI must not open confirmation", previous, ShadowDialog.getLatestDialog());
            assertTrue(selected.exists()); assertTrue(other.exists());
            assertFalse(new ViewModelProvider(fragment).get(PhotoActionsViewModel.class).isBusy());
        } finally { selected.delete(); other.delete(); }
    }

    private void deliverEditedUri(int resultCode, Uri uri) throws Exception {
        deliverEditedResult(resultCode, uri == null ? null : new Intent().setData(uri));
    }

    private void deliverEditedResult(int resultCode, Intent intent) throws Exception {
        java.lang.reflect.Method method = PhotosFragment.class.getDeclaredMethod("onPhotoEdited", ActivityResult.class);
        method.setAccessible(true);
        method.invoke(fragment, new ActivityResult(resultCode, intent));
    }

    private File createEditedFile() throws Exception {
        File directory = new File(RuntimeEnvironment.getApplication().getCacheDir(), "album_photo_edits");
        assertTrue(directory.isDirectory() || directory.mkdirs());
        File file = File.createTempFile("edit-output-", ".png", directory);
        try (FileOutputStream stream = new FileOutputStream(file)) { stream.write(new byte[]{1, 2, 3}); }
        return file;
    }

    private Uri editedUri(File file) {
        // Windows Robolectric canonical paths do not match FileProvider's Unix separator.
        // This is the URI shape generated by its configured cache-path mapping.
        boolean share = file.getParentFile().getName().equals("photo-share");
        String root = share ? "photo_share" : "album_photo_edits";
        return new Uri.Builder().scheme("content")
                .authority(RuntimeEnvironment.getApplication().getPackageName() + (share ? ".photo-files" : ".photo-edit-files"))
                .appendPath(root).appendPath(file.getName()).build();
    }

    private void openAlbum(long id, long owner, Boolean canUpload) throws Exception {
        TabLayout tabs = fragment.requireView().findViewById(R.id.photos_tabs);
        if (tabs.getSelectedTabPosition() != 1) tabs.getTabAt(1).select();
        JSONObject album = new JSONObject().put("id", id).put("owner_id", owner)
                .put("title", "Synthetic").put("size", 0);
        if (canUpload != null) album.put("can_upload", canUpload ? 1 : 0);
        JSONObject response = new JSONObject().put("response", new JSONObject()
                .put("items", new JSONArray().put(album)).put("count", 1));
        fragment.lastCallback("photos.getAlbums").success(response);
        RecyclerView list = view(R.id.photos_list);
        PhotosAdapter adapter = (PhotosAdapter) list.getAdapter();
        assertNotNull(adapter);
        assertEquals(1, adapter.getItemCount());
        RecyclerView.ViewHolder holder = adapter.onCreateViewHolder(list, adapter.getItemViewType(0));
        adapter.onBindViewHolder(holder, 0);
        holder.itemView.performClick();
    }
    private void goBack() { view(R.id.photos_back_albums).performClick(); }
    private boolean available(int id) {
        View target = view(id);
        return target.getVisibility() == View.VISIBLE && target.isEnabled();
    }
    private <T extends View> T view(int id) { return fragment.requireView().findViewById(id); }

    public static class Host extends AppCompatActivity {
        OfflinePhotos fragment;
        @Override protected void onCreate(Bundle state) {
            super.onCreate(state);
            FrameLayout frame = new FrameLayout(this);
            frame.setId(R.id.content); setContentView(frame);
            if (state == null) {
                fragment = new OfflinePhotos();
                getSupportFragmentManager().beginTransaction().replace(R.id.content, fragment).commitNow();
            } else fragment = (OfflinePhotos) getSupportFragmentManager().findFragmentById(R.id.content);
        }
    }
    public static class OfflinePhotos extends PhotosFragment {
        final List<String> methods = new ArrayList<>();
        final List<VKApi.Callback> callbacks = new ArrayList<>();
        @Override public ViewModelProvider.Factory getDefaultViewModelProviderFactory() {
            // AndroidViewModelFactory's singleton can retain a previous Robolectric
            // test's Application and therefore read another test's session/cache.
            return new ViewModelProvider.AndroidViewModelFactory(requireActivity().getApplication());
        }
        @Override protected void requestPhotos(String method, String params, VKApi.Callback callback) {
            methods.add(method); callbacks.add(callback);
        }
        VKApi.Callback lastCallback(String method) {
            for (int i = methods.size() - 1; i >= 0; i--) if (methods.get(i).equals(method)) return callbacks.get(i);
            throw new AssertionError("Expected offline request " + method);
        }
    }
}
