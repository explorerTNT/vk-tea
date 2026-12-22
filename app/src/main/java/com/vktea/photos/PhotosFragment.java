package com.vktea.photos;

import android.os.Bundle;
import android.net.Uri;
import android.app.Activity;
import android.content.Intent;
import android.text.InputFilter;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.TextView;
import android.widget.Toast;
import android.widget.Button;
import android.widget.EditText;
import android.widget.LinearLayout;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.fragment.app.Fragment;
import androidx.appcompat.app.AlertDialog;
import androidx.activity.result.ActivityResultLauncher;
import androidx.activity.result.ActivityResult;
import androidx.activity.result.contract.ActivityResultContracts;
import androidx.lifecycle.ViewModelProvider;
import androidx.recyclerview.widget.GridLayoutManager;
import androidx.recyclerview.widget.RecyclerView;
import androidx.swiperefreshlayout.widget.SwipeRefreshLayout;

import com.vktea.R;
import com.vktea.api.VKApi;
import com.vktea.auth.Session;
import com.vktea.pin.PinGuard;

import org.json.JSONArray;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.List;

/**
 * Раздел фотографий: «Все фото» (photos.getAll) и «Альбомы» (photos.getAlbums -> photos.get),
 * как табовый PhotosFragment Coffee.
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
    private final Runnable lockListener = this::onPinLocked;
    private PhotoActionsViewModel actions;
    private AlertDialog actionDialog;
    private boolean destroyingView;
    private final ActivityResultLauncher<String> photoPicker = registerForActivityResult(
            new ActivityResultContracts.GetContent(), this::onPhotoPicked);
    private final ActivityResultLauncher<Intent> photoEditor = registerForActivityResult(
            new ActivityResultContracts.StartActivityForResult(), this::onPhotoEdited);

    @Override public void onCreate(@Nullable Bundle state) {
        super.onCreate(state);
        actions = new ViewModelProvider(this).get(PhotoActionsViewModel.class);
    }

    @Nullable @Override
    public View onCreateView(@NonNull LayoutInflater inflater, @Nullable ViewGroup parent,
                             @Nullable Bundle savedInstanceState) {
        return inflater.inflate(R.layout.fragment_photos, parent, false);
    }

    @Override public void onViewCreated(@NonNull View view, @Nullable Bundle savedInstanceState) {
        super.onViewCreated(view, savedInstanceState);
        destroyingView = false;
        sessionGeneration = Session.generation();
        if (actions.viewSession != sessionGeneration) {
            actions.albumsTab = false; actions.currentAlbum = null; actions.clearPicker(); actions.discardEdited();
            actions.viewSession = sessionGeneration;
        }
        albumsTab = actions.albumsTab;
        openAlbum = actions.currentAlbum;
        Session.addChangeListener(sessionListener);
        PinGuard.addLockListener(lockListener);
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
                actions.currentAlbum = album;
                reload(true);
            }
        });
        GridLayoutManager grid = createGridLayoutManager();
        if (com.vktea.ui.AppearanceSettings.isStyleB(requireContext())) {
            // Six virtual spans give two album cards or three photographs per row.
            grid.setSpanCount(6);
            grid.setSpanSizeLookup(new GridLayoutManager.SpanSizeLookup() {
                @Override public int getSpanSize(int position) { return adapter.isAlbumMode() ? 3 : 2; }
            });
        }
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
        view.findViewById(R.id.photos_back_albums).setOnClickListener(v -> {
            openAlbum = null; actions.currentAlbum = null; actions.clearPicker(); actions.discardEdited(); reload(true);
        });
        view.findViewById(R.id.photos_create_album).setOnClickListener(v -> albumForm(null));
        view.findViewById(R.id.photos_upload).setOnClickListener(v -> selectPhoto());
        view.findViewById(R.id.photos_edit_album).setOnClickListener(v -> albumForm(openAlbum));
        view.findViewById(R.id.photos_delete_album).setOnClickListener(v -> deleteAlbum());
        actions.busy.observe(getViewLifecycleOwner(), ignored -> updateActions());
        actions.result.observe(getViewLifecycleOwner(), result -> {
            if (result == null) return;
            actions.result.setValue(null);
            if (result.session != Session.generation() || !isAdded() || getView() == null) return;
            Toast.makeText(requireContext(), result.message, Toast.LENGTH_LONG).show();
            if (result.success) {
                if ((result.action == 1 || result.action == 2) && openAlbum != null && openAlbum.id == result.album) {
                    openAlbum = null; actions.currentAlbum = null; reload(true);
                } else if (result.action == 0 && albumsTab && openAlbum == null
                        || result.action != 0 && openAlbum != null && openAlbum.id == result.album) reload(false);
            }
            updateActions();
        });
        com.google.android.material.tabs.TabLayout tabs = view.findViewById(R.id.photos_tabs);
        if (com.vktea.ui.AppearanceSettings.isStyleB(requireContext())) com.vktea.ui.StyleBCards.tabs(tabs);
        if (albumsTab) tabs.getTabAt(1).select();
        tabs
                .addOnTabSelectedListener(new com.google.android.material.tabs.TabLayout.OnTabSelectedListener() {
                    @Override public void onTabSelected(com.google.android.material.tabs.TabLayout.Tab tab) {
                        albumsTab = tab.getPosition() == 1;
                        actions.albumsTab = albumsTab;
                        openAlbum = null;
                        actions.currentAlbum = null; actions.clearPicker(); actions.discardEdited();
                        reload(true);
                    }
                    @Override public void onTabUnselected(com.google.android.material.tabs.TabLayout.Tab tab) { }
                    @Override public void onTabReselected(com.google.android.material.tabs.TabLayout.Tab tab) { }
                });
        reload(true);
        if (actions.pendingUri != null) showUploadConfirmation();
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
        updateActions();
    }

    private void onSessionChanged() {
        if (!isAdded() || getView() == null || sessionGeneration == Session.generation()) return;
        sessionGeneration = Session.generation();
        openAlbum = null;
        actions.currentAlbum = null; actions.clearPicker(); actions.discardEdited(); actions.viewSession = sessionGeneration;
        if (actionDialog != null) { actionDialog.dismiss(); actionDialog = null; }
        reload(true);
    }

    @Override public void onDestroyView() {
        Session.removeChangeListener(sessionListener);
        PinGuard.removeLockListener(lockListener);
        requestGeneration++;
        loadingData = false;
        destroyingView = true;
        if (actionDialog != null) { AlertDialog old = actionDialog; actionDialog = null; old.dismiss(); }
        super.onDestroyView();
    }

    /** Dialog windows are separate from the activity cover; close them on lock. */
    private void onPinLocked() {
        if (actions == null) return;
        if (actionDialog != null) {
            AlertDialog old = actionDialog;
            actionDialog = null;
            old.dismiss();
        }
        // Keep pickerUri until the editor returns: it identifies the original and
        // prevents cleanup from ever deleting a selected source file.
        actions.discardEdited();
    }

    private boolean pinLocked() {
        android.content.Context context = getContext();
        return context == null || PinGuard.isLocked(context);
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

    private boolean currentSession(long generation) {
        return isAdded() && getView() != null && generation == sessionGeneration
                && generation == Session.generation() && Session.isAuthorized(requireContext());
    }

    private boolean ownAlbum(@Nullable PhotosModels.AlbumEntry album) {
        if (album == null || album.id <= 0 || !currentSession(sessionGeneration)) return false;
        try { return album.ownerId > 0 && album.ownerId == Long.parseLong(Session.getUserId(requireContext())); }
        catch (RuntimeException ignored) { return false; }
    }

    private void updateActions() {
        if (getView() == null) return;
        boolean albumList = albumsTab && openAlbum == null;
        boolean inside = albumsTab && openAlbum != null;
        boolean own = inside && ownAlbum(openAlbum);
        boolean enabled = !actions.isBusy() && currentSession(sessionGeneration);
        getView().findViewById(R.id.photos_actions).setVisibility(albumsTab ? View.VISIBLE : View.GONE);
        setAction(R.id.photos_back_albums, inside, enabled);
        setAction(R.id.photos_create_album, albumList, enabled);
        setAction(R.id.photos_upload, own && openAlbum.canUpload, enabled);
        setAction(R.id.photos_edit_album, own, enabled);
        setAction(R.id.photos_delete_album, own, enabled);
    }
    private void setAction(int id, boolean visible, boolean enabled) {
        View button = requireView().findViewById(id);
        button.setVisibility(visible ? View.VISIBLE : View.GONE); button.setEnabled(enabled);
    }

    private boolean reconcileAlbum(long album) {
        PhotoAlbumMutations.State state = PhotoAlbumMutations.state(requireContext(), album);
        if (state == PhotoAlbumMutations.State.READY) return true;
        if (state == PhotoAlbumMutations.State.IN_FLIGHT) { Toast.makeText(requireContext(), R.string.photos_working, Toast.LENGTH_SHORT).show(); return false; }
        long generation = sessionGeneration;
        actionDialog = new AlertDialog.Builder(requireContext()).setTitle(R.string.photos_unknown_title)
                .setMessage(R.string.photos_unknown_explanation).setNegativeButton(android.R.string.cancel, null)
                .setPositiveButton(R.string.photos_unknown_acknowledge, (d, w) -> {
                    if (currentSession(generation)) PhotoAlbumMutations.acknowledge(requireContext(), album);
                }).show();
        return false;
    }

    private void albumForm(@Nullable PhotosModels.AlbumEntry album) {
        final long generation = sessionGeneration;
        if (!currentSession(generation) || actions.isBusy() || (album != null && !ownAlbum(album))) return;
        long id = album == null ? 0 : album.id;
        if (!reconcileAlbum(id)) return;
        LinearLayout form = new LinearLayout(requireContext()); form.setOrientation(LinearLayout.VERTICAL);
        int pad = (int) (20 * getResources().getDisplayMetrics().density); form.setPadding(pad, 0, pad, 0);
        EditText title = new EditText(requireContext()); title.setHint(R.string.photos_album_title_hint);
        title.setFilters(new InputFilter[]{new InputFilter.LengthFilter(255)});
        EditText description = new EditText(requireContext()); description.setHint(R.string.photos_album_description_hint);
        description.setFilters(new InputFilter[]{new InputFilter.LengthFilter(2048)});
        if (album != null) { title.setText(album.title); description.setText(album.description); }
        form.addView(title); form.addView(description);
        actionDialog = new AlertDialog.Builder(requireContext())
                .setTitle(album == null ? R.string.photos_create_album : R.string.photos_edit_album).setView(form)
                .setNegativeButton(android.R.string.cancel, null).setPositiveButton(R.string.photos_confirm, null).create();
        AlertDialog dialog = actionDialog;
        dialog.setOnShowListener(v -> dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener(b -> {
            if (!currentSession(generation) || (album != null && (!ownAlbum(album) || openAlbum != album))) { dialog.dismiss(); return; }
            String value = title.getText().toString().trim();
            if (value.isEmpty()) { title.setError(getString(R.string.photos_album_title_hint)); return; }
            String details = description.getText().toString();
            if (album != null && !album.descriptionKnown && details.isEmpty()) details = null;
            dialog.dismiss(); actions.album(album == null ? 0 : 1, id, value, details);
        }));
        dialog.show();
    }

    private void deleteAlbum() {
        final PhotosModels.AlbumEntry album = openAlbum;
        final long generation = sessionGeneration;
        if (!ownAlbum(album) || actions.isBusy() || !reconcileAlbum(album.id)) return;
        actionDialog = new AlertDialog.Builder(requireContext()).setTitle(R.string.photos_delete_album)
                .setMessage(getString(R.string.photos_album_delete_confirm, album.title))
                .setNegativeButton(android.R.string.cancel, null).setPositiveButton(R.string.photos_delete_album, (d, w) -> {
                    if (currentSession(generation) && openAlbum == album && ownAlbum(album)) actions.album(2, album.id, null, null);
                }).show();
    }

    private void selectPhoto() {
        final PhotosModels.AlbumEntry album = openAlbum;
        if (pinLocked() || !ownAlbum(album) || !album.canUpload || actions.isBusy()) return;
        if (actions.uploader.isBlocked(album.id)) {
            final long generation = sessionGeneration;
            actionDialog = new AlertDialog.Builder(requireContext()).setTitle(R.string.photos_unknown_title)
                    .setMessage(R.string.photos_unknown_explanation).setNegativeButton(android.R.string.cancel, null)
                    .setPositiveButton(R.string.photos_unknown_acknowledge, (d, w) -> {
                        if (currentSession(generation) && openAlbum == album) actions.uploader.acknowledgeUnknown(album.id);
                    }).show();
            return;
        }
        actions.pickerSession = sessionGeneration; actions.pickerAlbum = album.id;
        actions.pickerOwner = album.ownerId; actions.pickerTitle = album.title;
        photoPicker.launch("image/*");
    }

    private void onPhotoPicked(@Nullable Uri uri) {
        if (pinLocked()) {
            actions.clearPicker();
            if (getActivity() != null) PinGuard.rejectResultIfLocked(getActivity());
            return;
        }
        final long generation = actions.pickerSession, albumId = actions.pickerAlbum, owner = actions.pickerOwner;
        final PhotosModels.AlbumEntry album = openAlbum;
        if (uri == null || !currentSession(generation) || !ownAlbum(album) || !album.canUpload
                || album.id != albumId || album.ownerId != owner) { actions.clearPicker(); return; }
        actions.pickerUri = uri;
        try {
            photoEditor.launch(new Intent(requireContext(), PhotoCropActivity.class).setData(uri)
                    .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION));
        } catch (RuntimeException failure) {
            actions.clearPicker();
            Toast.makeText(requireContext(), R.string.photos_action_failed, Toast.LENGTH_LONG).show();
        }
    }

    private void onPhotoEdited(ActivityResult result) {
        Uri uri = result == null || result.getData() == null ? null : result.getData().getData();
        android.content.Context context = getContext();
        final long generation = actions.pickerSession, albumId = actions.pickerAlbum, owner = actions.pickerOwner;
        final String title = actions.pickerTitle;
        final Uri original = actions.pickerUri;
        if (pinLocked()) {
            actions.clearPicker();
            // Only a known original lets us prove the returned URI is not that original.
            if (context != null && original != null && !original.equals(uri))
                PhotoEditProcessor.deleteOwned(context.getApplicationContext(), uri);
            if (getActivity() != null) PinGuard.rejectResultIfLocked(getActivity());
            return;
        }
        boolean originalSelected = result != null && result.getData() != null
                && result.getData().getBooleanExtra("original", false) && uri != null && uri.equals(original);
        actions.clearPicker();
        final PhotosModels.AlbumEntry album = openAlbum;
        if (result == null || result.getResultCode() != Activity.RESULT_OK || uri == null
                || context == null || (!originalSelected && !PhotoEditProcessor.isOwned(context.getApplicationContext(), uri))
                || !currentSession(generation) || !ownAlbum(album) || !album.canUpload
                || album.id != albumId || album.ownerId != owner) {
            if (context != null && (original == null || !original.equals(uri))) PhotoEditProcessor.deleteOwned(context.getApplicationContext(), uri);
            return;
        }
        actions.discardEdited();
        actions.pendingUri = uri; actions.pendingSession = generation; actions.pendingAlbum = albumId;
        actions.pendingOwner = owner; actions.pendingTitle = title; actions.pendingOwned = !originalSelected;
        showUploadConfirmation();
    }

    private void showUploadConfirmation() {
        if (pinLocked()) { actions.discardEdited(); return; }
        final long generation = actions.pendingSession, albumId = actions.pendingAlbum, owner = actions.pendingOwner;
        final String title = actions.pendingTitle;
        final PhotosModels.AlbumEntry album = openAlbum;
        if (actions.pendingUri == null || !currentSession(generation) || !ownAlbum(album) || !album.canUpload
                || album.id != albumId || album.ownerId != owner) { actions.discardEdited(); return; }
        actionDialog = new AlertDialog.Builder(requireContext()).setTitle(R.string.photos_upload)
                .setMessage(getString(R.string.photos_upload_confirm, title))
                .setNegativeButton(android.R.string.cancel, null).setPositiveButton(R.string.photos_confirm, (d, w) -> {
                    if (!pinLocked() && currentSession(generation) && openAlbum == album && ownAlbum(album) && album.canUpload
                            && actions.pendingUri != null) {
                        boolean owned = actions.pendingOwned;
                        actions.upload(actions.takeEdited(), albumId, owned);
                    }
                }).show();
        actionDialog.setOnDismissListener(d -> {
            if (!destroyingView && actionDialog == d) { actionDialog = null; actions.discardEdited(); }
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
