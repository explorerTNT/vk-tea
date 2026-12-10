package com.vktea.feed;

import static org.junit.Assert.assertEquals;

import android.content.Context;
import android.graphics.drawable.ColorDrawable;
import android.view.ContextThemeWrapper;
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
}
