package com.vktea.feed;

import static org.junit.Assert.*;

import android.content.Context;
import android.view.Menu;
import android.view.MenuItem;
import android.view.View;
import android.widget.PopupMenu;
import androidx.recyclerview.widget.LinearLayoutManager;
import androidx.recyclerview.widget.RecyclerView;
import com.vktea.R;
import org.json.JSONObject;
import org.junit.After;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.Robolectric;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.android.controller.ActivityController;
import org.robolectric.annotation.Config;
import org.robolectric.shadows.ShadowPopupMenu;
import java.util.ArrayList;
import java.util.Collections;

@RunWith(RobolectricTestRunner.class)
@Config(sdk = 28)
public class PostPhotoBatchMenuTest {
    private ActivityController<? extends android.app.Activity> controller;
    @After public void cleanup() {
        PopupMenu popup = ShadowPopupMenu.getLatestPopupMenu();
        if (popup != null) popup.dismiss();
        if (controller != null) controller.close();
        PostActivity.currentPost = null;
        RuntimeEnvironment.getApplication().getSharedPreferences("appearance", Context.MODE_PRIVATE)
                .edit().remove("style_b").commit();
    }

    @Test public void feedMenuPreservesExistingActionsAndExposesSaveInBothStyles() {
        for (boolean styleB : new boolean[]{false, true}) {
            setStyle(styleB);
            ActivityController<PostPhotoIntegrationTest.WallHost> host = Robolectric.buildActivity(PostPhotoIntegrationTest.WallHost.class).setup();
            controller = host;
            RecyclerView parent = new RecyclerView(host.get());
            parent.setLayoutManager(new LinearLayoutManager(host.get()));
            FeedAdapter adapter = new FeedAdapter(null);
            adapter.addAll(Collections.singletonList(post()));
            FeedAdapter.PostViewHolder holder = adapter.onCreateViewHolder(parent, 0);
            adapter.onBindViewHolder(holder, 0);
            holder.options.performClick();
            PopupMenu popup = ShadowPopupMenu.getLatestPopupMenu();
            assertNotNull(popup);
            assertNotNull(find(popup.getMenu(), host.get().getString(R.string.menu_copy_link)));
            MenuItem save = find(popup.getMenu(), host.get().getString(R.string.post_photos_save_all));
            assertNotNull(save);
            assertTrue(popup.getMenu().performIdentifierAction(save.getItemId(), 0));
            popup.dismiss();
            host.close(); controller = null;
        }
    }

    @Test @SuppressWarnings({"rawtypes", "unchecked"})
    public void openedPostAndWallProvideTheSameSaveAction() throws Exception {
        setStyle(true);
        PostActivity.currentPost = post();
        ActivityController<PostPhotoIntegrationTest.OfflinePost> detail = Robolectric.buildActivity(PostPhotoIntegrationTest.OfflinePost.class).setup();
        controller = detail;
        RecyclerView detailList = detail.get().findViewById(R.id.post_list);
        RecyclerView.Adapter detailAdapter = detailList.getAdapter();
        RecyclerView.ViewHolder detailHolder = detailAdapter.onCreateViewHolder(detailList, 0);
        detailAdapter.onBindViewHolder(detailHolder, 0);
        View options = detailHolder.itemView.findViewById(R.id.post_options);
        assertEquals(View.VISIBLE, options.getVisibility());
        options.performClick();
        assertNotNull(find(ShadowPopupMenu.getLatestPopupMenu().getMenu(), detail.get().getString(R.string.post_photos_save_all)));
        ShadowPopupMenu.getLatestPopupMenu().dismiss();
        detail.close(); controller = null;

        ActivityController<PostPhotoIntegrationTest.WallHost> host = Robolectric.buildActivity(PostPhotoIntegrationTest.WallHost.class).setup();
        controller = host;
        host.get().profile.profileCallback.success(new JSONObject("{\"response\":[{\"id\":42,\"first_name\":\"Тест\"}]}"));
        host.get().profile.wallCallback.success(new JSONObject("{\"response\":{\"items\":[{\"id\":9,\"from_id\":42,"
                + "\"attachments\":[{\"type\":\"photo\",\"photo\":{\"id\":5,\"owner_id\":42,"
                + "\"sizes\":[{\"type\":\"x\",\"width\":900,\"height\":600,\"url\":\"file:///synthetic.png\"}]}}]}]}}"));
        RecyclerView wall = host.get().profile.requireView().findViewById(R.id.profile_wall);
        RecyclerView.Adapter wallAdapter = wall.getAdapter();
        RecyclerView.ViewHolder wallHolder = wallAdapter.onCreateViewHolder(wall, wallAdapter.getItemViewType(1));
        wallAdapter.onBindViewHolder(wallHolder, 1);
        wallHolder.itemView.findViewById(R.id.post_options).performClick();
        assertNotNull(find(ShadowPopupMenu.getLatestPopupMenu().getMenu(), host.get().getString(R.string.post_photos_save_all)));
    }

    private static void setStyle(boolean enabled) {
        RuntimeEnvironment.getApplication().getSharedPreferences("appearance", Context.MODE_PRIVATE)
                .edit().putBoolean("style_b", enabled).commit();
    }
    private static MenuItem find(Menu menu, String title) {
        for (int i = 0; i < menu.size(); i++) if (title.contentEquals(menu.getItem(i).getTitle())) return menu.getItem(i);
        return null;
    }
    private static Post post() {
        return new Post(42, "Тест", null, "", 0, new ArrayList<>(Collections.singletonList("file:///synthetic.png")),
                0, 0, 0, 0, false, Post.TYPE_POST, 42, 9);
    }
}
