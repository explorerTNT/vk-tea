package com.vktea.feed;

import static org.junit.Assert.*;
import android.content.Context;
import org.json.JSONArray;
import org.json.JSONObject;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.annotation.Config;
import java.io.IOException;
import java.util.ArrayList;
import java.util.Collections;
import java.util.concurrent.atomic.AtomicInteger;

@RunWith(RobolectricTestRunner.class)
@Config(sdk = 29)
public class PostPhotoResolverTest {
    private final Context context = RuntimeEnvironment.getApplication();
    @Test public void fetchesCompleteWallAndRepostWithoutTenPhotoLimitOrDuplicates() throws Exception {
        Post post = wall(); post.accessKey = "synthetic-key";
        AtomicInteger requests = new AtomicInteger(); JSONObject response = completeResponse(12);
        PostPhotoResolver.Discovery found = PostPhotoResolver.resolve(context, new PostPhotoResolver.Snapshot(post),
                () -> {}, (ctx, ref, check, callback) -> {
                    requests.incrementAndGet(); assertEquals("42_9_synthetic-key", ref); callback.success(response);
                });
        assertEquals(1, requests.get()); assertTrue(found.complete); assertEquals(13, found.sources.size());
        assertEquals("https://example.test/1", found.sources.get(0));
        assertEquals("https://example.test/13", found.sources.get(12));
    }
    @Test public void apiFailureKeepsKnownPhotosAndMarksTheSetIncomplete() throws Exception {
        Post post = wall(); post.photoUrls.add("https://example.test/known");
        PostPhotoResolver.Discovery found = PostPhotoResolver.resolve(context, new PostPhotoResolver.Snapshot(post),
                () -> {}, (ctx, ref, check, callback) -> callback.error(new IOException("synthetic")));
        assertEquals(Collections.singletonList("https://example.test/known"), found.sources); assertFalse(found.complete);
    }
    @Test public void incompletePhotoEventDoesNotGuessAnUnrelatedAlbum() throws Exception {
        Post post = new Post(42, "", null, "", 0, new ArrayList<>(Collections.singletonList("https://example.test/a")),
                0, 0, 0, 0, false, Post.TYPE_PHOTO, 42, 3);
        AtomicInteger requests = new AtomicInteger();
        PostPhotoResolver.Discovery found = PostPhotoResolver.resolve(context, new PostPhotoResolver.Snapshot(post),
                () -> {}, (ctx, ref, check, callback) -> requests.incrementAndGet());
        assertEquals(0, requests.get()); assertFalse(found.complete); assertEquals(1, found.sources.size());
    }
    private static Post wall() { return new Post(42, "", null, "", 0, new ArrayList<>(), 0, 0, 0, 0, false, Post.TYPE_POST, 42, 9); }
    private static JSONObject photo(int id) throws Exception {
        return new JSONObject().put("type", "photo").put("photo", new JSONObject().put("id", id).put("owner_id", 42)
                .put("sizes", new JSONArray().put(new JSONObject().put("type", "w").put("width", 1000)
                        .put("height", 500).put("url", "https://example.test/" + id))));
    }
    private static JSONObject completeResponse(int count) throws Exception {
        JSONArray own = new JSONArray(); for (int id = 1; id <= count; id++) own.put(photo(id));
        JSONObject original = new JSONObject().put("attachments", new JSONArray().put(photo(1)).put(photo(count + 1)));
        JSONObject post = new JSONObject().put("owner_id", 42).put("id", 9).put("attachments", own)
                .put("copy_history", new JSONArray().put(original));
        return new JSONObject().put("response", new JSONObject().put("items", new JSONArray().put(post)));
    }
}
