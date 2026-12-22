package com.vktea.feed;

import static org.junit.Assert.*;
import static org.robolectric.Shadows.shadowOf;

import android.content.Context;
import android.content.Intent;
import android.view.View;
import android.widget.EditText;

import androidx.recyclerview.widget.RecyclerView;

import com.vktea.R;

import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.Robolectric;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.android.controller.ActivityController;
import org.robolectric.annotation.Config;

import java.util.Collections;

/** Style selection must not remove the existing post and reply actions. */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 28)
public class StyleBFeedTest {
    private Context context;
    private ActivityController<? extends android.app.Activity> controller;

    @Before public void setUp() {
        context = RuntimeEnvironment.getApplication();
        context.getSharedPreferences("appearance", Context.MODE_PRIVATE).edit().putBoolean("style_b", true).commit();
    }

    @After public void tearDown() {
        if (controller != null) controller.close();
        PostActivity.currentPost = null;
        context.getSharedPreferences("appearance", Context.MODE_PRIVATE).edit().remove("style_b").commit();
    }

    @Test public void feedCardOpensPostAndClassicCardStaysUnchanged() {
        ActivityController<PostPhotoIntegrationTest.WallHost> host = Robolectric.buildActivity(PostPhotoIntegrationTest.WallHost.class).setup();
        controller = host;
        RecyclerView parent = new RecyclerView(host.get());
        parent.setLayoutManager(new androidx.recyclerview.widget.LinearLayoutManager(parent.getContext()));
        FeedAdapter adapter = new FeedAdapter(null);
        adapter.addAll(Collections.singletonList(post()));
        FeedAdapter.PostViewHolder card = adapter.onCreateViewHolder(parent, 0);
        adapter.onBindViewHolder(card, 0);
        assertTrue(card.itemView.getClipToOutline());
        assertEquals(View.GONE, card.itemView.findViewById(R.id.post_divider).getVisibility());
        card.comments.performClick();
        Intent opened = shadowOf(host.get()).getNextStartedActivity();
        assertEquals(PostActivity.class.getName(), opened.getComponent().getClassName());

        context.getSharedPreferences("appearance", Context.MODE_PRIVATE).edit().putBoolean("style_b", false).commit();
        FeedAdapter.PostViewHolder classic = adapter.onCreateViewHolder(parent, 0);
        assertFalse(classic.itemView.getClipToOutline());
        assertEquals(View.VISIBLE, classic.itemView.findViewById(R.id.post_divider).getVisibility());
    }

    @Test public void styledPostDetailKeepsReplyInteraction() {
        PostActivity.currentPost = post();
        ActivityController<PostPhotoIntegrationTest.OfflinePost> detail = Robolectric.buildActivity(PostPhotoIntegrationTest.OfflinePost.class).setup();
        controller = detail;
        PostActivity activity = detail.get();
        RecyclerView list = activity.findViewById(R.id.post_list);
        PostActivity.PostAdapter adapter = (PostActivity.PostAdapter) list.getAdapter();
        adapter.setComments(Collections.singletonList(new PostActivity.Comment(1, 42, "Иван Тест", "", "Привет", 0, 0, false)));
        RecyclerView.ViewHolder post = adapter.onCreateViewHolder(list, adapter.getItemViewType(0));
        adapter.onBindViewHolder(post, 0);
        assertTrue(post.itemView.getClipToOutline());
        RecyclerView.ViewHolder comment = adapter.onCreateViewHolder(list, adapter.getItemViewType(1));
        adapter.onBindViewHolder(comment, 1);
        comment.itemView.performClick();
        assertTrue(((EditText) activity.findViewById(R.id.post_input)).getText().toString().contains("Иван"));
    }

    private static Post post() {
        return new Post(42, "Synthetic", null, "Текст", 0, Collections.emptyList(), 0, 2, 0, 0,
                false, Post.TYPE_POST, 42, 9);
    }
}
