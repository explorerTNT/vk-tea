package com.vktea.photos;

import android.os.Bundle;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.TextView;
import android.widget.Toast;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.fragment.app.Fragment;
import androidx.recyclerview.widget.GridLayoutManager;
import androidx.recyclerview.widget.RecyclerView;
import androidx.swiperefreshlayout.widget.SwipeRefreshLayout;

import com.vktea.R;
import com.vktea.api.VKApi;
import com.vktea.auth.Session;

import org.json.JSONArray;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.List;

/**
 * Раздел фотографий: «Все фото» (photos.getAll) и «Альбомы» (photos.getAlbums -> photos.get),
 * как табовый PhotosFragment Coffee. Только чтение; действия выполняются в просмотрщике.
 */
public class PhotosFragment extends Fragment {

    private static final int PAGE_SIZE = 60;

    private RecyclerView list;
    private SwipeRefreshLayout refresh;
    private View stateView, loadingView, retry;
    private TextView stateText;
    private PhotosAdapter adapter;
    private boolean loadingData;
    private boolean albumsTab;
    private int nextOffset;
    private boolean hasMore = true;
    @Nullable private PhotosModels.AlbumEntry openAlbum;
    private long sessionGeneration = -1;
    private int requestGeneration;
    private final Runnable sessionListener = this::onSessionChanged;

    @Nullable @Override
    public View onCreateView(@NonNull LayoutInflater inflater, @Nullable ViewGroup parent,
                             @Nullable Bundle savedInstanceState) {
        return inflater.inflate(R.layout.fragment_photos, parent, false);
    }

    @Override public void onViewCreated(@NonNull View view, @Nullable Bundle savedInstanceState) {
        super.onViewCreated(view, savedInstanceState);
        sessionGeneration = Session.generation();
        albumsTab = false;
        openAlbum = null;
        Session.addChangeListener(sessionListener);
        list = view.findViewById(R.id.photos_list);
        refresh = view.findViewById(R.id.photos_refresh);
        stateView = view.findViewById(R.id.photos_state);
        stateText = view.findViewById(R.id.photos_state_text);
        loadingView = view.findViewById(R.id.photos_loading);
        retry = view.findViewById(R.id.photos_retry);
        adapter = new PhotosAdapter(new PhotosAdapter.Listener() {
            @Override public void openPhoto(int index) { PhotosFragment.this.openViewer(index); }
            @Override public void openAlbum(PhotosModels.AlbumEntry album) {
                if (sessionGeneration != Session.generation()) {
                    onSessionChanged();
                    return;
                }
                PhotosFragment.this.openAlbum = album;
                reload(true);
            }
        });
        GridLayoutManager grid = createGridLayoutManager();
        list.setLayoutManager(grid);
        list.setAdapter(adapter);
        com.vktea.util.RecyclerSteady.steady(list);
        list.addOnScrollListener(new RecyclerView.OnScrollListener() {
            @Override public void onScrolled(@NonNull RecyclerView recyclerView, int dx, int dy) {
                if (dy <= 0 || albumsTab && openAlbum == null) return;
                int last = grid.findLastVisibleItemPosition();
                if (last >= adapter.getItemCount() - 6 && hasMore && !loadingData) load(false);
            }
        });
        refresh.setOnRefreshListener(() -> reload(false));
        retry.setOnClickListener(v -> reload(false));
        view.<com.google.android.material.tabs.TabLayout>findViewById(R.id.photos_tabs)
                .addOnTabSelectedListener(new com.google.android.material.tabs.TabLayout.OnTabSelectedListener() {
                    @Override public void onTabSelected(com.google.android.material.tabs.TabLayout.Tab tab) {
                        albumsTab = tab.getPosition() == 1;
                        openAlbum = null;
                        reload(true);
                    }
                    @Override public void onTabUnselected(com.google.android.material.tabs.TabLayout.Tab tab) { }
                    @Override public void onTabReselected(com.google.android.material.tabs.TabLayout.Tab tab) { }
                });
        reload(true);
    }

    private void reload(boolean clearVisible) {
        requestGeneration++;
        loadingData = false;
        nextOffset = 0;
        hasMore = true;
        if (clearVisible) adapter.clear(albumsTab && openAlbum == null);
        stateView.setVisibility(View.GONE);
        retry.setVisibility(View.GONE);
        loadingView.setVisibility(View.GONE);
        load(true);
        if (!loadingData) refresh.setRefreshing(false);
    }

    private void onSessionChanged() {
        if (!isAdded() || getView() == null || sessionGeneration == Session.generation()) return;
        sessionGeneration = Session.generation();
        openAlbum = null;
        reload(true);
    }

    @Override public void onDestroyView() {
        Session.removeChangeListener(sessionListener);
        requestGeneration++;
        loadingData = false;
        super.onDestroyView();
    }

    private void openViewer(int index) {
        if (sessionGeneration != Session.generation()) {
            onSessionChanged();
            return;
        }
        List<PhotosModels.PhotoEntry> photos = adapter.currentPhotos();
        ArrayList<String> urls = new ArrayList<>(photos.size());
        ArrayList<com.vktea.feed.ViewerPhoto> metas = new ArrayList<>(photos.size());
        for (PhotosModels.PhotoEntry photo : photos) {
            urls.add(photo.url);
            metas.add(photo.meta);
        }
        com.vktea.feed.PostPhotosRenderer.openViewer(requireContext(), urls, metas, index);
    }

    private void load(boolean restart) {
        if (sessionGeneration != Session.generation()) {
            onSessionChanged();
            return;
        }
        if (loadingData || !Session.isAuthorized(requireContext())) return;
        loadingData = true;
        final int generation = ++requestGeneration;
        final long requestSession = Session.generation();
        final int requestedOffset = nextOffset;
        if (restart) loadingView.setVisibility(adapter.getItemCount() == 0 ? View.VISIBLE : View.GONE);
        boolean wantAlbums = openAlbum == null && albumsTab;
        String method;
        String params;
        if (openAlbum != null) {
            method = "photos.get";
            params = "owner_id=" + Session.getUserId(requireContext())
                    + "&album_id=" + openAlbum.id
                    + "&count=" + PAGE_SIZE + "&offset=" + nextOffset
                    + "&extended=1&photo_sizes=1";
        } else if (wantAlbums) {
            method = "photos.getAlbums";
            params = "owner_id=" + Session.getUserId(requireContext())
                    + "&need_covers=1&photo_sizes=1";
        } else {
            method = "photos.getAll";
            params = "owner_id=" + Session.getUserId(requireContext())
                    + "&extended=1&photo_sizes=1&count=" + PAGE_SIZE + "&offset=" + nextOffset;
        }
        requestPhotos(method, params, new VKApi.Callback() {
            @Override public void success(JSONObject response) {
                if (!isCurrentRequest(generation, requestSession)) return;
                JSONObject data = response == null ? null : response.optJSONObject("response");
                JSONArray items = data == null ? null : data.optJSONArray("items");
                int total = data == null ? 0 : data.optInt("count", 0);
                // VKApi delivers callbacks on the main thread. The request's target,
                // offset and session are fixed when it starts, never read from the
                // currently selected tab after a later navigation.
                loadingData = false;
                loadingView.setVisibility(View.GONE);
                refresh.setRefreshing(false);
                retry.setVisibility(View.GONE);
                if (wantAlbums) {
                    List<PhotosModels.AlbumEntry> albums = PhotosModels.parseAlbums(items);
                    adapter.showAlbums(albums);
                    stateText.setText(R.string.photos_empty_albums);
                    stateView.setVisibility(albums.isEmpty() ? View.VISIBLE : View.GONE);
                    return;
                }
                List<PhotosModels.PhotoEntry> photos = PhotosModels.parsePhotos(items);
                adapter.showPhotos(photos, requestedOffset > 0);
                int received = items == null ? 0 : items.length();
                nextOffset = requestedOffset + received;
                hasMore = received > 0 && (total <= 0 || nextOffset < total);
                if (photos.isEmpty() && adapter.photoCount() == 0) {
                    stateText.setText(R.string.photos_empty_all);
                    stateView.setVisibility(View.VISIBLE);
                } else {
                    stateView.setVisibility(View.GONE);
                }
            }

            @Override public void error(Exception e) {
                if (!isCurrentRequest(generation, requestSession)) return;
                loadingData = false;
                loadingView.setVisibility(View.GONE);
                refresh.setRefreshing(false);
                if (adapter.getItemCount() == 0) {
                    stateText.setText(R.string.photos_load_failed);
                    retry.setVisibility(View.VISIBLE);
                    stateView.setVisibility(View.VISIBLE);
                } else {
                    Toast.makeText(requireContext(), R.string.photos_load_failed,
                            Toast.LENGTH_SHORT).show();
                }
            }
        });
    }

    protected void requestPhotos(String method, String params, VKApi.Callback callback) {
        VKApi.get(requireContext(), method, params, callback);
    }

    protected GridLayoutManager createGridLayoutManager() {
        return new GridLayoutManager(requireContext(), 3);
    }

    private boolean isCurrentRequest(int generation, long requestSession) {
        return isAdded() && getView() != null && generation == requestGeneration
                && requestSession == Session.generation();
    }
}
