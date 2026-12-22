package com.vktea.ui;

import static org.junit.Assert.*;
import static org.robolectric.Shadows.shadowOf;

import android.content.Context;
import android.graphics.Color;
import android.graphics.drawable.ColorDrawable;
import android.os.Looper;
import android.widget.ImageView;
import androidx.media3.common.MediaItem;
import com.vktea.R;
import com.vktea.auth.Session;
import org.junit.After;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.annotation.Config;

@RunWith(RobolectricTestRunner.class)
@Config(sdk = 28)
public class AudioStyleBArtworkTest {
    @After public void cleanup() {
        Session.clear(RuntimeEnvironment.getApplication());
        shadowOf(Looper.getMainLooper()).idle();
    }

    @Test public void asynchronousDrawableCannotBeAppliedToReusedOrStaleRow() {
        Context context = RuntimeEnvironment.getApplication();
        Session.save(context, "synthetic-token", "1");
        shadowOf(Looper.getMainLooper()).idle();
        ImageView view = new ImageView(context);
        MediaItem first = new MediaItem.Builder().setMediaId("vk-audio:42_1").build();
        MediaItem second = new MediaItem.Builder().setMediaId("vk-audio:42_2").build();
        AudioStyleBArtwork.bind(view, first);
        Object oldBinding = view.getTag(R.id.audio_style_b_artwork);
        ColorDrawable cover = new ColorDrawable(Color.RED);
        assertTrue(AudioStyleBArtwork.applyIfCurrent(view, oldBinding, cover));
        AudioStyleBArtwork.bind(view, second);
        Object newBinding = view.getTag(R.id.audio_style_b_artwork);
        assertFalse(AudioStyleBArtwork.applyIfCurrent(view, oldBinding, cover));
        Session.save(context, "other-synthetic-token", "2");
        assertFalse(AudioStyleBArtwork.applyIfCurrent(view, newBinding, cover));
        shadowOf(Looper.getMainLooper()).idle();
        assertNotSame(cover, view.getDrawable());
        AudioStyleBArtwork.clear(view);
    }
}
