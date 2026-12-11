package com.vktea.videos;

import static org.junit.Assert.*;
import static org.robolectric.Shadows.shadowOf;

import android.content.Context;
import android.content.Intent;
import android.os.Bundle;
import android.widget.FrameLayout;
import androidx.appcompat.app.AppCompatActivity;
import androidx.recyclerview.widget.RecyclerView;
import com.vktea.R;
import com.vktea.api.VKApi;
import com.vktea.auth.Session;
import com.vktea.feed.VideoPlayerActivity;
import org.json.JSONObject;
import org.junit.After;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.Robolectric;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.android.controller.ActivityController;
import org.robolectric.annotation.Config;

/** A synthetic response exercises the real video-card launch without contacting VK. */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 28)
public class VideosLaunchMetadataTest {
    private ActivityController<Host> controller;

    @After public void cleanup() {
        if (controller != null) controller.close();
        Session.clear(RuntimeEnvironment.getApplication());
        RuntimeEnvironment.getApplication().getSharedPreferences("appearance", Context.MODE_PRIVATE)
                .edit().remove("style_b").commit();
    }

    @Test @SuppressWarnings({"rawtypes", "unchecked"})
    public void selectedVideoSuppliesIdentityAccessKeyTitleAndViews() throws Exception {
        RuntimeEnvironment.getApplication().getSharedPreferences("appearance", Context.MODE_PRIVATE)
                .edit().putBoolean("style_b", true).commit();
        controller = Robolectric.buildActivity(Host.class).setup();
        Host host = controller.get();
        assertNotNull(host.fragment.callback);
        host.fragment.callback.success(new JSONObject("{\"response\":{\"count\":1,\"items\":[{"
                + "\"id\":12,\"owner_id\":34,\"title\":\"Test title\",\"views\":245,"
                + "\"access_key\":\"synthetic-key\"}]}}"));
        RecyclerView list = host.fragment.requireView().findViewById(R.id.videos_list);
        RecyclerView.Adapter adapter = list.getAdapter();
        assertNotNull(adapter);
        assertEquals(1, adapter.getItemCount());
        RecyclerView.ViewHolder holder = adapter.onCreateViewHolder(list, adapter.getItemViewType(0));
        adapter.onBindViewHolder(holder, 0);
        holder.itemView.performClick();
        Intent started = shadowOf(host).getNextStartedActivity();
        assertNotNull(started);
        assertEquals(VideoPlayerActivity.class.getName(), started.getComponent().getClassName());
        assertEquals(34, started.getLongExtra("owner_id", 0));
        assertEquals(12, started.getLongExtra("video_id", 0));
        assertEquals("synthetic-key", started.getStringExtra("access_key"));
        assertEquals("Test title", started.getStringExtra(VideoPlayerActivity.EXTRA_TITLE));
        assertEquals(245, started.getLongExtra(VideoPlayerActivity.EXTRA_VIEWS, 0));
    }

    public static class Host extends AppCompatActivity {
        OfflineVideos fragment;
        @Override protected void onCreate(Bundle state) {
            super.onCreate(state);
            Session.save(this, "synthetic-token", "1");
            FrameLayout container = new FrameLayout(this);
            container.setId(R.id.content);
            setContentView(container);
            fragment = new OfflineVideos();
            getSupportFragmentManager().beginTransaction().replace(R.id.content, fragment).commitNow();
        }
    }

    public static class OfflineVideos extends VideosFragment {
        VKApi.Callback callback;
        @Override protected void request(String method, String params, VKApi.Callback callback) {
            this.callback = callback;
        }
    }
}
