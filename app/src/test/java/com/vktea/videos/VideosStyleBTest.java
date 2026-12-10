package com.vktea.videos;

import static org.junit.Assert.*;
import android.content.Context;
import android.view.View;
import android.widget.LinearLayout;
import androidx.recyclerview.widget.RecyclerView;
import com.vktea.R;
import com.vktea.ui.TeaActivity;
import org.junit.After;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.Robolectric;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.annotation.Config;
import java.util.concurrent.atomic.AtomicInteger;

@RunWith(RobolectricTestRunner.class)
@Config(sdk = 28)
public class VideosStyleBTest {
    @After public void cleanup() {
        RuntimeEnvironment.getApplication().getSharedPreferences("appearance", Context.MODE_PRIVATE).edit().clear().commit();
    }
    @Test public void styleBCardRetainsAllBindingTargetsAndClick() {
        RuntimeEnvironment.getApplication().getSharedPreferences("appearance", Context.MODE_PRIVATE)
                .edit().putBoolean("style_b", true).commit();
        try (org.robolectric.android.controller.ActivityController<TeaActivity> controller =
                     Robolectric.buildActivity(TeaActivity.class).setup()) {
            RecyclerView parent = new RecyclerView(controller.get());
            parent.setLayoutManager(new androidx.recyclerview.widget.LinearLayoutManager(parent.getContext()));
            View card = VideosFragment.createVideoCard(parent);
            assertEquals(LinearLayout.HORIZONTAL, ((LinearLayout) card).getOrientation());
            assertTrue(card.getClipToOutline());
            assertNotNull("Card keeps its selectable foreground", card.getForeground());
            assertNotNull(card.findViewById(R.id.video_preview));
            assertNotNull(card.findViewById(R.id.video_duration));
            assertNotNull(card.findViewById(R.id.video_title));
            assertNotNull(card.findViewById(R.id.video_meta));
            AtomicInteger clicks = new AtomicInteger();
            card.setOnClickListener(v -> clicks.incrementAndGet());
            card.performClick();
            assertEquals(1, clicks.get());
        }
    }
    @Test public void classicCardRetainsOriginalVerticalLayout() {
        RuntimeEnvironment.getApplication().getSharedPreferences("appearance", Context.MODE_PRIVATE).edit().clear().commit();
        try (org.robolectric.android.controller.ActivityController<TeaActivity> controller =
                     Robolectric.buildActivity(TeaActivity.class).setup()) {
            RecyclerView parent = new RecyclerView(controller.get());
            parent.setLayoutManager(new androidx.recyclerview.widget.LinearLayoutManager(parent.getContext()));
            View card = VideosFragment.createVideoCard(parent);
            assertEquals(LinearLayout.VERTICAL, ((LinearLayout) card).getOrientation());
            assertFalse(card.getClipToOutline());
        }
    }
}
