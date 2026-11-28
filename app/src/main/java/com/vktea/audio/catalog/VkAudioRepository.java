package com.vktea.audio.catalog;

import android.content.Context;

import java.util.List;

/** Explicit, cancellable catalog operations. Callbacks are delivered only on the main thread. */
public interface VkAudioRepository extends AutoCloseable {
    interface Callback<T> {
        void onSuccess(T result);
        void onError(VkAudioError error);
    }

    interface Request {
        void cancel();
        boolean isCanceled();
    }

    static VkAudioRepository create(Context context) {
        return new DefaultVkAudioRepository(context.getApplicationContext());
    }

    Request getMyAudio(int offset, int count, Callback<VkAudioPage> callback);

    /** audios are validated owner_id_id[_access_key] identities, never media URLs. */
    Request getById(List<String> audios, Callback<List<VkAudioTrack>> callback);

    /** Fetches lyrics only after an explicit user action. */
    default Request getLyrics(long lyricsId, Callback<String> callback) { throw new UnsupportedOperationException(); }
    /** One Coffee-compatible page; no pagination contract is assumed. */
    default Request getRecommendations(String targetAudio, Callback<VkAudioPage> callback) { throw new UnsupportedOperationException(); }
    /** Personal recommendations for the current account; separate from target-audio similarity. */
    default Request getPersonalRecommendations(Callback<VkAudioPage> callback) { throw new UnsupportedOperationException(); }

    // Defaults preserve compatibility with offline repositories that only implement the catalog.
    default Request search(String query, int offset, int count, Callback<VkAudioPage> callback) { throw new UnsupportedOperationException(); }
    default Request getPlaylists(int offset, int count, Callback<List<VkAudioPlaylist>> callback) { throw new UnsupportedOperationException(); }
    /** Preserves server row count, even if invalid rows cannot be displayed. */
    default Request getPlaylistsPage(int offset, int count, Callback<VkAudioPlaylistPage> callback) { throw new UnsupportedOperationException(); }
    default Request getPlaylistAudio(VkAudioPlaylist playlist, int offset, int count, Callback<VkAudioPage> callback) { throw new UnsupportedOperationException(); }
    default Request createPlaylist(String title, Callback<Boolean> callback) { throw new UnsupportedOperationException(); }
    default Request renamePlaylist(VkAudioPlaylist playlist, String title, Callback<Boolean> callback) { throw new UnsupportedOperationException(); }
    default Request deletePlaylist(VkAudioPlaylist playlist, Callback<Boolean> callback) { throw new UnsupportedOperationException(); }
    default Request changeLibrary(VkAudioTrack track, boolean add, Callback<Boolean> callback) { throw new UnsupportedOperationException(); }
    default Request changePlaylist(VkAudioPlaylist playlist, VkAudioTrack track, boolean add, Callback<Boolean> callback) { throw new UnsupportedOperationException(); }

    @Override
    void close();
}
