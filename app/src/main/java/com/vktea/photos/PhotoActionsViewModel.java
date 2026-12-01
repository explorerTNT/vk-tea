package com.vktea.photos;

import android.app.Application;
import android.net.Uri;
import androidx.annotation.NonNull;
import androidx.lifecycle.AndroidViewModel;
import androidx.lifecycle.MutableLiveData;
import com.vktea.auth.Session;

/** Retains in-flight operations and picker identity through configuration changes. */
public final class PhotoActionsViewModel extends AndroidViewModel {
    static final class Result {
        final long session;
        final boolean success;
        final int message;
        final int action;
        final long album;
        Result(long session, boolean success, int message, int action, long album) {
            this.session = session; this.success = success; this.message = message; this.action = action; this.album = album;
        }
    }
    final MutableLiveData<Result> result = new MutableLiveData<>();
    final MutableLiveData<Boolean> busy = new MutableLiveData<>(false);
    final PhotoAlbumUploader uploader;
    long pickerSession = -1, pickerAlbum, pickerOwner;
    String pickerTitle;
    Uri pickerUri;
    Uri pendingUri;
    boolean pendingOwned;
    long pendingSession = -1, pendingAlbum, pendingOwner;
    String pendingTitle;
    boolean albumsTab;
    long viewSession = -1;
    PhotosModels.AlbumEntry currentAlbum;

    public PhotoActionsViewModel(@NonNull Application app) { super(app); uploader = new PhotoAlbumUploader(app); }
    boolean isBusy() { return Boolean.TRUE.equals(busy.getValue()); }
    void clearPicker() { pickerSession = -1; pickerAlbum = 0; pickerOwner = 0; pickerTitle = null; pickerUri = null; }
    Uri takeEdited() {
        Uri value = pendingUri;
        pendingUri = null; pendingSession = -1; pendingAlbum = 0; pendingOwner = 0; pendingTitle = null; pendingOwned = false;
        return value;
    }
    void discardEdited() { boolean owned = pendingOwned; Uri uri = takeEdited(); if (owned) PhotoEditProcessor.deleteOwned(getApplication(), uri); }
    void upload(Uri uri, long album, boolean owned) {
        if (isBusy()) { if (owned) PhotoEditProcessor.deleteOwned(getApplication(), uri); return; }
        final long generation = Session.generation();
        busy.setValue(true);
        boolean started = uploader.upload(uri, album, outcome -> {
            if (owned) PhotoEditProcessor.deleteOwned(getApplication(), uri);
            busy.setValue(false);
            int message;
            switch (outcome) {
                case SUCCESS: message = com.vktea.R.string.photos_action_success; break;
                case INVALID_FILE: message = com.vktea.R.string.photos_invalid_file; break;
                case TOO_LARGE: message = com.vktea.R.string.photos_file_too_large; break;
                case UNKNOWN: message = com.vktea.R.string.photos_action_unknown; break;
                case SESSION_CHANGED: message = com.vktea.R.string.photos_session_changed; break;
                default: message = com.vktea.R.string.photos_action_failed; break;
            }
            result.setValue(new Result(generation, outcome == PhotoAlbumUploader.Result.SUCCESS, message, 3, album));
        });
        if (!started) { if (owned) PhotoEditProcessor.deleteOwned(getApplication(), uri); busy.setValue(false); result.setValue(new Result(generation, false, com.vktea.R.string.photos_action_failed, 3, album)); }
    }
    void album(int action, long album, String title, String description) {
        if (isBusy()) return;
        final long generation = Session.generation();
        busy.setValue(true);
        PhotoAlbumMutations.Callback callback = outcome -> {
            busy.setValue(false);
            int message;
            switch (outcome) {
                case SUCCESS: message = com.vktea.R.string.photos_action_success; break;
                case UNKNOWN: case BLOCKED_UNKNOWN: message = com.vktea.R.string.photos_action_unknown; break;
                case SESSION_CHANGED: message = com.vktea.R.string.photos_session_changed; break;
                default: message = com.vktea.R.string.photos_action_failed; break;
            }
            result.setValue(new Result(generation, outcome == PhotoAlbumMutations.Result.SUCCESS, message, action, album));
        };
        if (action == 0) PhotoAlbumMutations.create(getApplication(), title, description, callback);
        else if (action == 1) PhotoAlbumMutations.edit(getApplication(), album, title, description, callback);
        else PhotoAlbumMutations.delete(getApplication(), album, callback);
    }
    @Override protected void onCleared() { discardEdited(); super.onCleared(); }
}
