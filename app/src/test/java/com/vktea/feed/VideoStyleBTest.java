package com.vktea.feed;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertSame;
import static org.junit.Assert.assertTrue;

import android.content.Context;
import android.graphics.drawable.ColorDrawable;
import android.view.ContextThemeWrapper;
import android.view.LayoutInflater;
import android.view.View;
import android.widget.LinearLayout;
import android.widget.TextView;
import androidx.media3.ui.PlayerView;
import com.google.android.material.progressindicator.CircularProgressIndicator;
import com.vktea.R;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.annotation.Config;

@RunWith(RobolectricTestRunner.class)
@Config(sdk = 28)
@androidx.annotation.OptIn(markerClass = androidx.media3.common.util.UnstableApi.class)
public class VideoStyleBTest {
    @Test public void styleBColorsTheExistingPlayerAndLoadingIndicator() {
        Context context = new ContextThemeWrapper(RuntimeEnvironment.getApplication(), R.style.Theme_VKTea);
        PlayerView player = new PlayerView(context);
        CircularProgressIndicator loading = new CircularProgressIndicator(context);
        VideoPlayerActivity.styleBControls(player, loading);
        assertEquals(0xff141119, ((ColorDrawable) player.getBackground()).getColor());
        assertEquals(0xffc69aff, loading.getIndicatorColor()[0]);
    }

    @Test public void metadataShowsOnlyKnownFields() {
        Context context = new ContextThemeWrapper(RuntimeEnvironment.getApplication(), R.style.Theme_VKTea);
        View page = LayoutInflater.from(context).inflate(R.layout.activity_video_player_style_b, null);
        TextView heading = page.findViewById(R.id.video_b_title);
        TextView meta = page.findViewById(R.id.video_b_meta);
        TextView description = page.findViewById(R.id.video_b_description);
        VideoPlayerActivity.renderStyleBMetadata(page, "", 0, 0, "");
        assertEquals(context.getString(R.string.list_videos), heading.getText().toString());
        assertEquals(View.GONE, meta.getVisibility());
        assertEquals(View.GONE, description.getVisibility());

        VideoPlayerActivity.renderStyleBMetadata(page, "  Тестовое видео  ", 1234, 1700000000L, "Точное описание");
        assertEquals("Тестовое видео", heading.getText().toString());
        assertEquals(View.VISIBLE, meta.getVisibility());
        assertTrue(meta.getText().toString().contains(context.getString(R.string.videos_views,
                java.text.NumberFormat.getIntegerInstance().format(1234))));
        assertEquals(View.VISIBLE, description.getVisibility());
        assertEquals("Точное описание", description.getText().toString());
    }

    @Test public void rotationUsesTheSamePlayerAndRestoresPortraitPage() {
        Context context = new ContextThemeWrapper(RuntimeEnvironment.getApplication(), R.style.Theme_VKTea);
        View page = LayoutInflater.from(context).inflate(R.layout.activity_video_player_style_b, null);
        View player = page.findViewById(R.id.video_view);
        assertNotNull(player);
        View container = page.findViewById(R.id.video_b_player_container);
        VideoPlayerActivity.configureStyleBLayout(page, false, 360);
        LinearLayout.LayoutParams portrait = (LinearLayout.LayoutParams) container.getLayoutParams();
        assertEquals(203, portrait.height);
        assertEquals(0f, portrait.weight, 0f);
        assertEquals(View.VISIBLE, page.findViewById(R.id.video_b_info_scroll).getVisibility());

        VideoPlayerActivity.configureStyleBLayout(page, true, 640);
        LinearLayout.LayoutParams landscape = (LinearLayout.LayoutParams) container.getLayoutParams();
        assertEquals(0, landscape.height);
        assertEquals(1f, landscape.weight, 0f);
        assertEquals(View.GONE, page.findViewById(R.id.video_b_toolbar).getVisibility());
        assertEquals(View.GONE, page.findViewById(R.id.video_b_info_scroll).getVisibility());
        assertSame(player, page.findViewById(R.id.video_view));

        VideoPlayerActivity.configureStyleBLayout(page, false, 320);
        assertEquals(180, ((LinearLayout.LayoutParams) container.getLayoutParams()).height);
        assertEquals(View.VISIBLE, page.findViewById(R.id.video_b_toolbar).getVisibility());
        assertEquals(View.VISIBLE, page.findViewById(R.id.video_b_info_scroll).getVisibility());
        assertSame(player, page.findViewById(R.id.video_view));
    }

}
