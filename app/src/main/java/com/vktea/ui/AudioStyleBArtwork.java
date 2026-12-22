package com.vktea.ui;

import android.net.Uri;
import android.graphics.drawable.Drawable;
import android.widget.ImageView;

import androidx.media3.common.MediaItem;
import androidx.annotation.Nullable;

import com.bumptech.glide.Glide;
import com.bumptech.glide.load.engine.DiskCacheStrategy;
import com.bumptech.glide.load.DataSource;
import com.bumptech.glide.load.engine.GlideException;
import com.bumptech.glide.request.RequestListener;
import com.bumptech.glide.request.target.Target;
import com.vktea.R;
import com.vktea.audio.CurrentAudioArtwork;
import com.vktea.audio.AudioListArtwork;
import com.vktea.auth.Session;
import java.lang.ref.WeakReference;
import java.util.ArrayList;
import java.util.Map;
import java.util.WeakHashMap;

/** Use only embedded or explicitly granted local cover art; never fetch URLs from metadata. */
final class AudioStyleBArtwork {
    private static final int MAX_BYTES = 8 * 1024 * 1024;
    private static final Map<ImageView, Binding> BOUND = new WeakHashMap<>();
    private static final class Binding {
        final String id;
        final long session;
        Binding(String id, long session) { this.id = id; this.session = session; }
    }
    static { Session.addChangeListener(AudioStyleBArtwork::clearStaleViews); }

    private AudioStyleBArtwork() { }

    static void bind(ImageView view, @Nullable MediaItem item) {
        Object source = null;
        String id = item == null ? "" : item.mediaId;
        Binding binding = new Binding(id, Session.generation());
        view.setTag(R.id.audio_style_b_artwork, binding);
        BOUND.put(view, binding);
        if (item != null) {
            byte[] data = item.mediaMetadata.artworkData;
            Uri uri = item.mediaMetadata.artworkUri;
            if (data != null && data.length > 0 && data.length <= MAX_BYTES) source = data;
            else if (uri != null && "content".equals(uri.getScheme())) source = uri;
            else source = CurrentAudioArtwork.get(item.mediaId);
        }
        show(view, source, binding);
        if (source == null && !id.isEmpty()) {
            WeakReference<ImageView> target = new WeakReference<>(view);
            AudioListArtwork.request(id, bytes -> {
                ImageView current = target.get();
                if (current != null && current.getTag(R.id.audio_style_b_artwork) == binding
                        && binding.session == Session.generation()) show(current, bytes, binding);
            });
        }
    }

    private static void show(ImageView view, @Nullable Object source, Binding binding) {
        Glide.with(view.getContext().getApplicationContext()).load(source)
                .placeholder(R.drawable.audio_mini_placeholder)
                .error(R.drawable.audio_mini_placeholder).centerCrop().override(128, 128)
                .diskCacheStrategy(DiskCacheStrategy.NONE).skipMemoryCache(true)
                .listener(new RequestListener<Drawable>() {
                    @Override public boolean onLoadFailed(@Nullable GlideException error, Object model,
                            Target<Drawable> target, boolean first) { return false; }
                    @Override public boolean onResourceReady(Drawable resource, Object model,
                            Target<Drawable> target, DataSource dataSource, boolean first) {
                        applyIfCurrent(view, binding, resource);
                        return true;
                    }
                })
                .into(view);
    }

    /** Glide decodes asynchronously; guard the final drawable as well as the network response. */
    static boolean applyIfCurrent(ImageView view, Object binding, Drawable drawable) {
        synchronized (Session.class) {
            if (!(binding instanceof Binding) || view.getTag(R.id.audio_style_b_artwork) != binding
                    || ((Binding) binding).session != Session.generation()) return false;
            view.setImageDrawable(drawable);
            return true;
        }
    }

    private static void clearStaleViews() {
        long session = Session.generation();
        for (Map.Entry<ImageView, Binding> entry : new ArrayList<>(BOUND.entrySet())) {
            ImageView view = entry.getKey(); Binding binding = entry.getValue();
            if (view != null && binding.session != session
                    && view.getTag(R.id.audio_style_b_artwork) == binding) {
                clear(view);
                view.setImageResource(R.drawable.audio_mini_placeholder);
            }
        }
    }

    static void clear(ImageView view) {
        BOUND.remove(view);
        view.setTag(R.id.audio_style_b_artwork, null);
        Glide.with(view.getContext().getApplicationContext()).clear(view);
    }
}
