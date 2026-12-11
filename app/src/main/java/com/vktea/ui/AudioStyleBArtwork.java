package com.vktea.ui;

import android.net.Uri;
import android.widget.ImageView;

import androidx.media3.common.MediaItem;
import androidx.annotation.Nullable;

import com.bumptech.glide.Glide;
import com.vktea.R;
import com.vktea.audio.CurrentAudioArtwork;

/** Use only embedded or explicitly granted local cover art; never fetch URLs from metadata. */
final class AudioStyleBArtwork {
    private static final int MAX_BYTES = 8 * 1024 * 1024;

    private AudioStyleBArtwork() { }

    static void bind(ImageView view, @Nullable MediaItem item) {
        Object source = null;
        if (item != null) {
            byte[] data = item.mediaMetadata.artworkData;
            Uri uri = item.mediaMetadata.artworkUri;
            if (data != null && data.length > 0 && data.length <= MAX_BYTES) source = data;
            else if (uri != null && "content".equals(uri.getScheme())) source = uri;
            else source = CurrentAudioArtwork.get(item.mediaId);
        }
        Glide.with(view.getContext().getApplicationContext()).load(source)
                .placeholder(R.drawable.audio_mini_placeholder)
                .error(R.drawable.audio_mini_placeholder).centerCrop().override(128, 128)
                .into(view);
    }
}
