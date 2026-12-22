package com.vktea.ui;

import android.content.Context;
import android.net.Uri;
import androidx.media3.common.MediaItem;
import androidx.media3.common.MediaMetadata;
import androidx.media3.exoplayer.ExoPlayer;

/** QA-only helper: render a local synthetic item without connecting a MediaSession. */
public final class StyleBMiniPlayerPreview {
    private final ExoPlayer player;
    private final AudioMiniPlayerView view;

    public StyleBMiniPlayerPreview(Context context) {
        if (!AppearanceSettings.isStyleB(context)) throw new IllegalStateException("Style B context required");
        player = new ExoPlayer.Builder(context).build();
        MediaMetadata metadata = new MediaMetadata.Builder()
                .setTitle("Golden Hour").setArtist("Luna Hayes").build();
        player.setMediaItem(new MediaItem.Builder().setMediaId("synthetic-qa")
                .setUri(Uri.parse("asset:///synthetic-qa-not-opened"))
                .setMediaMetadata(metadata).build());
        // Never prepare or play: no datasource is opened, and no account is accessed.
        view = new AudioMiniPlayerView(context, null);
        view.render(player);
    }

    public AudioMiniPlayerView view() { return view; }
    public void release() { player.release(); }
}
