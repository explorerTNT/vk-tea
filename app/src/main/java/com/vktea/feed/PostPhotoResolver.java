package com.vktea.feed;

import android.content.Context;
import android.net.Uri;
import com.vktea.api.VKApi;
import org.json.JSONArray;
import org.json.JSONObject;
import java.io.IOException;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;

/** Resolve one wall post at selection time; never log source URLs, access keys or responses. */
final class PostPhotoResolver {
    interface Requester { void get(Context context, String ref, PhotoExports.Check check, VKApi.Callback callback); }
    static final Requester VK = (context, ref, check, callback) -> VKApi.getGuarded(context, "wall.getById",
            "posts=" + Uri.encode(ref) + "&extended=0&copy_history_depth=1&photo_sizes=1", callback,
            () -> { try { check.check(); return true; } catch (Exception denied) { return false; } });
    static final class Snapshot {
        final List<String> known; final long owner, id; final String accessKey; final boolean wall;
        Snapshot(Post post) {
            known = PostPhotoBatch.sources(post);
            wall = post != null && post.likeType == Post.TYPE_POST && post.likeOwnerId != 0 && post.likeItemId > 0;
            owner = wall ? post.likeOwnerId : 0;
            id = wall ? post.likeItemId : 0;
            accessKey = wall && post.accessKey != null ? post.accessKey : "";
        }
        boolean eligible() { return wall || !known.isEmpty(); }
    }
    static final class Discovery {
        final List<String> sources; final boolean complete;
        Discovery(List<String> sources, boolean complete) { this.sources = sources; this.complete = complete; }
    }
    private PostPhotoResolver() { }

    static Discovery resolve(Context app, Snapshot snapshot, PhotoExports.Check check, Requester requester)
            throws IOException {
        check.check();
        if (!snapshot.wall) return new Discovery(snapshot.known, false);
        String ref = snapshot.owner + "_" + snapshot.id + (snapshot.accessKey.isEmpty() ? "" : "_" + snapshot.accessKey);
        AtomicReference<JSONObject> response = new AtomicReference<>();
        AtomicBoolean closed = new AtomicBoolean();
        CountDownLatch done = new CountDownLatch(1);
        try {
            requester.get(app, ref, check, new VKApi.Callback() {
                @Override public void success(JSONObject result) { if (!closed.get()) response.set(result); done.countDown(); }
                @Override public void error(Exception ignored) { done.countDown(); }
            });
        } catch (RuntimeException unavailable) {
            check.check();
            return new Discovery(snapshot.known, false);
        }
        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(30);
        try {
            while (true) {
                check.check();
                if (done.await(200, TimeUnit.MILLISECONDS)) break;
                if (System.nanoTime() >= deadline) return new Discovery(snapshot.known, false);
            }
            check.check();
            Discovery parsed = parse(response.get(), snapshot.owner, snapshot.id);
            if (parsed == null || parsed.sources.size() < snapshot.known.size()) {
                return new Discovery(snapshot.known, false);
            }
            return parsed;
        } catch (InterruptedException stopped) {
            Thread.currentThread().interrupt();
            throw new IOException("Photo batch cancelled");
        } finally { closed.set(true); }
    }

    static Discovery parse(JSONObject response, long owner, long id) {
        if (response == null) return null;
        Object body = response.opt("response");
        JSONArray items = body instanceof JSONArray ? (JSONArray) body
                : body instanceof JSONObject ? ((JSONObject) body).optJSONArray("items") : null;
        if (items == null || items.length() == 0) return null;
        JSONObject item = items.optJSONObject(0);
        if (item == null || (item.has("owner_id") && item.optLong("owner_id") != owner)
                || (item.has("id") && item.optLong("id") != id)) return null;
        Post found = new Post(owner, "", null, "", 0, new ArrayList<>(), 0, 0, 0, 0,
                false, Post.TYPE_POST, owner, id);
        boolean[] complete = {true};
        collect(item, found, complete, 0);
        return new Discovery(PostPhotoBatch.sources(found), complete[0]);
    }

    private static void collect(JSONObject post, Post target, boolean[] complete, int depth) {
        if (depth > 8) { complete[0] = false; return; }
        JSONArray attachments = post.optJSONArray("attachments");
        if (attachments != null) for (int i = 0; i < attachments.length(); i++) {
            JSONObject attachment = attachments.optJSONObject(i);
            if (attachment == null || !"photo".equals(attachment.optString("type"))) continue;
            ViewerPhoto photo = ViewerPhoto.parse(attachment.optJSONObject("photo"));
            if (photo.url.isEmpty()) { complete[0] = false; continue; }
            target.photoUrls.add(photo.url);
            target.photoDetails.add(photo);
        }
        JSONArray history = post.optJSONArray("copy_history");
        if (history != null) for (int i = 0; i < history.length(); i++) {
            JSONObject original = history.optJSONObject(i);
            if (original != null) collect(original, target, complete, depth + 1);
            else complete[0] = false;
        }
    }
}
