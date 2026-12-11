package com.vktea.feed;

import static org.junit.Assert.*;

import android.content.Intent;
import android.os.Looper;
import android.view.View;

import androidx.recyclerview.widget.RecyclerView;

import com.vktea.R;
import com.vktea.api.VKApi;
import com.vktea.auth.Session;

import org.json.JSONObject;
import org.junit.After;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.Robolectric;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.android.controller.ActivityController;
import org.robolectric.annotation.Config;
import org.robolectric.annotation.LooperMode;
import org.robolectric.Shadows;

import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

@RunWith(RobolectricTestRunner.class)
@Config(sdk = 28)
@LooperMode(LooperMode.Mode.PAUSED)
public class PostThreadCommentsTest {
    private ActivityController<OfflinePost> controller;

    @After public void close() {
        if (controller != null) controller.close();
        PostActivity.currentPost = null;
    }

    private static JSONObject comments() throws Exception {
        return new JSONObject("{\"response\":{\"profiles\":[{\"id\":1,\"first_name\":\"A\",\"last_name\":\"User\"}],"
                + "\"groups\":[{\"id\":2,\"name\":\"Group\"}],\"items\":["
                + "{\"id\":10,\"from_id\":1,\"text\":\"parent\",\"thread\":{\"count\":3,\"items\":["
                + "{\"id\":11,\"from_id\":-2,\"text\":\"reply\",\"likes\":{\"count\":3,\"user_likes\":1}},"
                + "{\"id\":11,\"from_id\":-2},null,{\"text\":\"invalid\"}]}},"
                + "{\"id\":12,\"from_id\":1,\"text\":\"next\",\"thread\":{\"count\":1}},"
                + "{\"id\":13,\"thread\":{\"items\":[]}}]}}");
    }

    @Test public void nestedRepliesKeepOrderAuthorsLikesAndTargetPosition() throws Exception {
        List<PostActivity.Comment> result = PostActivity.parseComments(comments());
        assertEquals(4, result.size());
        assertEquals(10, result.get(0).id);
        assertFalse(result.get(0).nested);
        assertEquals("A User", result.get(0).author);
        assertEquals(11, result.get(1).id);
        assertTrue(result.get(1).nested);
        assertEquals("Group", result.get(1).author);
        assertEquals(3, result.get(1).likes);
        assertTrue(result.get(1).liked);
        assertEquals(12, result.get(2).id);
        assertEquals(3, result.get(0).totalReplies);
        assertEquals(1, result.get(0).shownReplies);
        assertEquals(1, result.get(2).totalReplies);
        assertEquals(0, result.get(2).shownReplies);
        assertEquals(2, PostActivity.commentPosition(result, 11));
        assertEquals(-1, PostActivity.commentPosition(result, 99));
        assertEquals(-1, PostActivity.commentPosition(result, 0));
    }

    @Test public void threadParametersApplyOnlyToWallComments() {
        Post wall = new Post(1, "A", null, "", 0, Collections.emptyList(),
                0, 0, 0, 0, false, Post.TYPE_POST, 1, 5);
        Post photo = new Post(1, "A", null, "", 0, Collections.emptyList(),
                0, 0, 0, 0, false, Post.TYPE_PHOTO, 1, 5);
        String wallParams = PostActivity.commentsRequestParams(wall, 11);
        assertTrue(wallParams.contains("post_id=5"));
        assertTrue(wallParams.contains("thread_items_count=10"));
        assertTrue(wallParams.contains("start_comment_id=11"));
        String photoParams = PostActivity.commentsRequestParams(photo, 11);
        assertTrue(photoParams.contains("photo_id=5"));
        assertFalse(photoParams.contains("thread_items_count"));
        assertFalse(photoParams.contains("start_comment_id"));
        assertEquals("type=comment&owner_id=1&item_id=11", PostActivity.commentLikeParams(wall, 11));
        assertEquals("type=photo_comment&owner_id=1&item_id=11", PostActivity.commentLikeParams(photo, 11));
    }

    @Test public void sameHolderRestoresIndentWhenReusedForParent() throws Exception {
        OfflinePost activity = start();
        activity.callbacks.get(0).success(comments());
        RecyclerView list = activity.findViewById(R.id.post_list);
        PostActivity.PostAdapter adapter = (PostActivity.PostAdapter) list.getAdapter();
        assertEquals(5, adapter.getItemCount());
        PostActivity.CommentHolder holder = (PostActivity.CommentHolder)
                adapter.onCreateViewHolder(list, adapter.getItemViewType(1));
        adapter.onBindViewHolder(holder, 1);
        int parentPadding = holder.itemView.getPaddingStart();
        assertEquals(View.VISIBLE, holder.threadSummary.getVisibility());
        assertEquals("Показано ответов: 1 из 3", holder.threadSummary.getText().toString());
        adapter.onBindViewHolder(holder, 2);
        assertEquals(View.GONE, holder.threadSummary.getVisibility());
        assertTrue(holder.itemView.getPaddingStart() > parentPadding);
        assertEquals("reply", holder.text.getText().toString());
        adapter.onBindViewHolder(holder, 3);
        assertEquals(parentPadding, holder.itemView.getPaddingStart());
        assertEquals("Показано ответов: 0 из 1", holder.threadSummary.getText().toString());
        adapter.onBindViewHolder(holder, 4);
        assertEquals(View.GONE, holder.threadSummary.getVisibility());
    }

    @Test public void attachmentOnlyHasLabelAndReusedAvatarIsCleared() throws Exception {
        OfflinePost activity = start();
        activity.callbacks.get(0).success(new JSONObject("{\"response\":{\"items\":["
                + "{\"id\":1,\"attachments\":[{\"type\":\"photo\"}]},"
                + "{\"id\":2,\"text\":\"Caption\",\"attachments\":[{\"type\":\"doc\"}]},"
                + "{\"id\":3,\"attachments\":[]}]}}"));
        RecyclerView list = activity.findViewById(R.id.post_list);
        PostActivity.PostAdapter adapter = (PostActivity.PostAdapter) list.getAdapter();
        PostActivity.CommentHolder holder = (PostActivity.CommentHolder)
                adapter.onCreateViewHolder(list, adapter.getItemViewType(1));
        holder.avatar.setImageResource(android.R.drawable.ic_menu_gallery);
        assertNotNull(holder.avatar.getDrawable());
        adapter.onBindViewHolder(holder, 1);
        assertEquals(activity.getString(R.string.chat_attachment_unknown), holder.text.getText().toString());
        assertNull(holder.avatar.getDrawable());
        adapter.onBindViewHolder(holder, 2);
        assertEquals("Caption", holder.text.getText().toString());
        adapter.onBindViewHolder(holder, 3);
        assertEquals("", holder.text.getText().toString());
    }

    @Test public void earlierResponseCannotReplaceNewerRequest() throws Exception {
        OfflinePost activity = start();
        Method load = PostActivity.class.getDeclaredMethod("loadComments");
        load.setAccessible(true);
        load.invoke(activity);
        activity.callbacks.get(1).success(comments());
        activity.callbacks.get(0).success(new JSONObject("{\"response\":{\"items\":[{\"id\":90}]}}"));
        RecyclerView list = activity.findViewById(R.id.post_list);
        PostActivity.PostAdapter adapter = (PostActivity.PostAdapter) list.getAdapter();
        assertEquals(5, adapter.getItemCount());
        PostActivity.CommentHolder holder = (PostActivity.CommentHolder)
                adapter.onCreateViewHolder(list, adapter.getItemViewType(1));
        adapter.onBindViewHolder(holder, 1);
        assertEquals("parent", holder.text.getText().toString());
    }

    @Test public void resultFromPriorSessionIsDiscarded() throws Exception {
        OfflinePost activity = start();
        Session.clear(activity);
        activity.callbacks.get(0).success(comments());
        RecyclerView list = activity.findViewById(R.id.post_list);
        assertEquals(1, list.getAdapter().getItemCount());
        Shadows.shadowOf(Looper.getMainLooper()).idle();
        assertTrue(activity.isFinishing());
        assertNull(list.getAdapter());
        assertNull(PostActivity.currentPost);
    }

    @Test public void clickBeforeSessionListenerRunsClosesScreen() throws Exception {
        OfflinePost activity = start();
        activity.callbacks.get(0).success(comments());
        RecyclerView list = activity.findViewById(R.id.post_list);
        PostActivity.PostAdapter adapter = (PostActivity.PostAdapter) list.getAdapter();
        PostActivity.CommentHolder holder = (PostActivity.CommentHolder)
                adapter.onCreateViewHolder(list, adapter.getItemViewType(1));
        adapter.onBindViewHolder(holder, 1);
        Session.clear(activity);
        holder.itemView.performClick();
        assertTrue(activity.isFinishing());
        assertNull(list.getAdapter());
        assertEquals(1, activity.callbacks.size());
    }

    private OfflinePost start() {
        PostActivity.currentPost = new Post(1, "Synthetic", null, "", 0,
                Collections.emptyList(), 0, 0, 0, 0, false, Post.TYPE_POST, 1, 5);
        Intent intent = new Intent().putExtra("target_comment_id", 11L);
        controller = Robolectric.buildActivity(OfflinePost.class, intent).setup();
        return controller.get();
    }

    public static class OfflinePost extends PostActivity {
        final List<VKApi.Callback> callbacks = new ArrayList<>();
        @Override protected void requestComments(VKApi.Callback callback) { callbacks.add(callback); }
    }
}
