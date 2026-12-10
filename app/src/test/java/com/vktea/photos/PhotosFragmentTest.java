package com.vktea.photos;

import static org.junit.Assert.*;
import static org.robolectric.Shadows.shadowOf;

import android.os.Bundle;
import android.os.Looper;
import android.widget.FrameLayout;

import androidx.appcompat.app.AppCompatActivity;
import androidx.recyclerview.widget.GridLayoutManager;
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
import org.robolectric.android.controller.ActivityController;
import org.robolectric.annotation.Config;
import org.robolectric.annotation.LooperMode;
import org.robolectric.RuntimeEnvironment;

import java.lang.reflect.Field;
import java.util.ArrayList;
import java.util.List;

@RunWith(RobolectricTestRunner.class)
@Config(sdk = 28)
@LooperMode(LooperMode.Mode.PAUSED)
public class PhotosFragmentTest {
    private ActivityController<Host> controller;
    private OfflinePhotos fragment;

    @Before public void open() {
        Session.save(RuntimeEnvironment.getApplication(), "synthetic-photo-token", "42");
        shadowOf(Looper.getMainLooper()).idle();
        controller = Robolectric.buildActivity(Host.class).setup().visible();
        fragment = controller.get().fragment;
    }

    @After public void close() {
        controller.close();
        Session.clear(RuntimeEnvironment.getApplication());
        shadowOf(Looper.getMainLooper()).idle();
    }

    @Test public void switchingWhileLoadingKeepsNewTabAndIgnoresLateResponse() throws Exception {
        assertEquals("photos.getAll", fragment.methods.get(0));
        tab(1);
        assertEquals("photos.getAlbums", fragment.methods.get(1));
        fragment.callbacks.get(0).success(photos(1, 1));
        assertEquals(0, adapter().getItemCount());
        fragment.callbacks.get(1).success(albums());
        assertTrue(adapter().isAlbumMode());
        assertEquals(1, adapter().getItemCount());
        tab(0);
        assertEquals("photos.getAll", fragment.methods.get(2));
        fragment.callbacks.get(2).success(photos(1, 1));
        assertFalse(adapter().isAlbumMode());
        assertEquals(1, adapter().getItemCount());
    }

    @Test public void albumScrollLoadsNextPageAndStopsAfterLast() throws Exception {
        tab(1);
        fragment.callbacks.get(1).success(albums());
        RecyclerView list = list();
        RecyclerView.ViewHolder album = adapter().onCreateViewHolder(list, adapter().getItemViewType(0));
        adapter().onBindViewHolder(album, 0);
        album.itemView.performClick();
        assertEquals("photos.get", fragment.methods.get(2));
        assertTrue(fragment.params.get(2).contains("album_id=9"));
        fragment.callbacks.get(2).success(photos(60, 63));
        assertEquals(60, adapter().photoCount());
        fragment.lastVisible = 59;
        fireScroll(list);
        assertEquals(4, fragment.methods.size());
        assertTrue(fragment.params.get(3).contains("offset=60"));
        fragment.callbacks.get(3).success(photos(3, 63));
        assertEquals(63, adapter().photoCount());
        fireScroll(list);
        assertEquals(4, fragment.methods.size());
    }

    @Test public void styleBUsesTwoAlbumColumnsAndPreservesAlbumOpening() throws Exception {
        android.content.SharedPreferences prefs = RuntimeEnvironment.getApplication()
                .getSharedPreferences("appearance", android.content.Context.MODE_PRIVATE);
        boolean existed = prefs.contains("style_b"), previous = prefs.getBoolean("style_b", false);
        try {
            assertEquals(3, ((GridLayoutManager) list().getLayoutManager()).getSpanCount());
            prefs.edit().putBoolean("style_b", true).commit();
            controller.recreate();
            fragment = controller.get().fragment;
            GridLayoutManager grid = (GridLayoutManager) list().getLayoutManager();
            assertEquals(6, grid.getSpanCount());
            assertEquals(2, grid.getSpanSizeLookup().getSpanSize(0));
            tab(1);
            fragment.callbacks.get(1).success(albums());
            assertEquals(3, grid.getSpanSizeLookup().getSpanSize(0));
            RecyclerView.ViewHolder holder = adapter().onCreateViewHolder(list(), adapter().getItemViewType(0));
            adapter().onBindViewHolder(holder, 0);
            assertTrue(holder.itemView.getClipToOutline());
            assertTrue(holder.itemView.performClick());
            assertEquals("photos.get", fragment.methods.get(2));
            assertTrue(fragment.params.get(2).contains("album_id=9"));
        } finally {
            android.content.SharedPreferences.Editor restore = prefs.edit();
            if (existed) restore.putBoolean("style_b", previous); else restore.remove("style_b");
            restore.commit();
        }
    }

    @Test public void detachedViewIgnoresLateCallbacksAndReloadsOnReattach() throws Exception {
        VKApi.Callback previous = fragment.callbacks.get(0);
        controller.get().getSupportFragmentManager().beginTransaction().detach(fragment).commitNow();
        previous.success(photos(1, 1));
        previous.error(new Exception());
        controller.get().getSupportFragmentManager().beginTransaction().attach(fragment).commitNow();
        assertEquals(2, fragment.methods.size());
        previous.success(photos(1, 1));
        assertEquals(0, adapter().getItemCount());
        fragment.callbacks.get(1).success(photos(2, 2));
        assertEquals(2, adapter().getItemCount());
    }

    @Test public void changingAccountImmediatelyInvalidatesOldResponseAndClearsVisiblePhotos() throws Exception {
        fragment.callbacks.get(0).success(photos(2, 2));
        assertEquals(2, adapter().getItemCount());
        tab(1);
        VKApi.Callback previous = fragment.callbacks.get(1);
        Session.save(RuntimeEnvironment.getApplication(), "synthetic-photo-token-b", "84");
        // Even before the listener runs, callbacks from the previous account are ignored.
        previous.success(albums());
        shadowOf(Looper.getMainLooper()).idle();
        assertEquals(0, adapter().getItemCount());
        assertEquals("photos.getAlbums", fragment.methods.get(2));
        assertTrue(fragment.params.get(2).contains("owner_id=84"));
        previous.success(albums());
        assertEquals(0, adapter().getItemCount());
        fragment.callbacks.get(2).success(albums());
        assertEquals(1, adapter().getItemCount());
    }

    @Test public void albumTapAfterAccountChangeCannotOpenOldAlbum() throws Exception {
        tab(1);
        fragment.callbacks.get(1).success(albums());
        RecyclerView.ViewHolder album = adapter().onCreateViewHolder(list(), adapter().getItemViewType(0));
        adapter().onBindViewHolder(album, 0);
        Session.save(RuntimeEnvironment.getApplication(), "synthetic-photo-token-b", "84");
        // The change listener is queued, but a tap must never use the previous account's album.
        album.itemView.performClick();
        assertEquals("photos.getAlbums", fragment.methods.get(2));
        assertTrue(fragment.params.get(2).contains("owner_id=84"));
        assertEquals(0, adapter().getItemCount());
        shadowOf(Looper.getMainLooper()).idle();
        assertEquals(3, fragment.methods.size());
    }

    @Test public void photoTapAfterAccountChangeCannotOpenOldViewer() throws Exception {
        fragment.callbacks.get(0).success(photos(1, 1));
        RecyclerView.ViewHolder photo = adapter().onCreateViewHolder(list(), adapter().getItemViewType(0));
        adapter().onBindViewHolder(photo, 0);
        Session.save(RuntimeEnvironment.getApplication(), "synthetic-photo-token-b", "84");
        photo.itemView.findViewById(R.id.photo_cell_image).performClick();
        assertNull(shadowOf(controller.get()).getNextStartedActivity());
        assertEquals(0, adapter().getItemCount());
        assertTrue(fragment.params.get(1).contains("owner_id=84"));
    }

    private void tab(int index) {
        TabLayout tabs = fragment.requireView().findViewById(R.id.photos_tabs);
        tabs.getTabAt(index).select();
    }
    private RecyclerView list() { return fragment.requireView().findViewById(R.id.photos_list); }
    private PhotosAdapter adapter() { return (PhotosAdapter) list().getAdapter(); }
    @SuppressWarnings("unchecked") private static void fireScroll(RecyclerView list) throws Exception {
        Field field = RecyclerView.class.getDeclaredField("mScrollListeners");
        field.setAccessible(true);
        List<RecyclerView.OnScrollListener> listeners = (List<RecyclerView.OnScrollListener>) field.get(list);
        for (RecyclerView.OnScrollListener listener : new ArrayList<>(listeners)) listener.onScrolled(list, 0, 1);
    }
    private static JSONObject albums() throws Exception {
        JSONArray items = new JSONArray().put(new JSONObject().put("id", 9).put("title", "Synthetic album").put("size", 63));
        return new JSONObject().put("response", new JSONObject().put("items", items).put("count", 1));
    }
    private static JSONObject photos(int count, int total) throws Exception {
        JSONArray items = new JSONArray();
        for (int i = 0; i < count; i++) items.put(new JSONObject().put("id", i + 1).put("owner_id", 42)
                .put("photo_604", "content://synthetic.photo/" + i));
        return new JSONObject().put("response", new JSONObject().put("items", items).put("count", total));
    }

    public static class Host extends AppCompatActivity {
        OfflinePhotos fragment;
        @Override protected void onCreate(Bundle state) {
            super.onCreate(state);
            FrameLayout frame = new FrameLayout(this); frame.setId(R.id.content); setContentView(frame);
            fragment = new OfflinePhotos();
            getSupportFragmentManager().beginTransaction().replace(R.id.content, fragment).commitNow();
        }
    }
    public static class OfflinePhotos extends PhotosFragment {
        final List<String> methods = new ArrayList<>(), params = new ArrayList<>();
        final List<VKApi.Callback> callbacks = new ArrayList<>();
        int lastVisible = -1;
        @Override protected void requestPhotos(String method, String parameters, VKApi.Callback callback) {
            methods.add(method); params.add(parameters); callbacks.add(callback);
        }
        @Override protected GridLayoutManager createGridLayoutManager() {
            return new GridLayoutManager(requireContext(), 3) {
                @Override public int findLastVisibleItemPosition() { return lastVisible; }
            };
        }
    }
}
