package com.vktea.feed;

import android.content.Intent;
import android.os.Bundle;
import android.text.method.LinkMovementMethod;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.EditText;
import android.widget.LinearLayout;
 import android.widget.ImageView;
import android.widget.TextView;
import android.widget.Toast;

import androidx.annotation.NonNull;
import androidx.appcompat.app.AppCompatActivity;
import androidx.core.content.ContextCompat;
import androidx.recyclerview.widget.LinearLayoutManager;
import androidx.recyclerview.widget.RecyclerView;

import com.bumptech.glide.Glide;
import com.bumptech.glide.request.RequestOptions;
import com.vktea.R;
import com.vktea.api.VKApi;
import com.vktea.auth.AuthWebViewActivity;
import com.vktea.util.RuDate;
import com.vktea.util.VkTextUtils;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.net.URLEncoder;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.atomic.AtomicLong;

public class PostActivity extends com.vktea.ui.TeaActivity {

    public static Post currentPost;

    public static void start(android.content.Context ctx, Post post) {
        long session = com.vktea.auth.Session.generation();
        currentPost = post;
        ctx.startActivity(new Intent(ctx, PostActivity.class).putExtra("post_session_generation", session));
    }

    public static void startById(android.content.Context ctx, long ownerId, long postId) {
        startById(ctx, ownerId, postId, 0);
    }

    public static void startById(android.content.Context ctx, long ownerId, long postId, long commentId) {
        currentPost = null;
        Intent intent = new Intent(ctx, PostActivity.class);
        intent.putExtra("owner_id", ownerId);
        intent.putExtra("post_id", postId);
        if (commentId > 0) intent.putExtra("target_comment_id", commentId);
        ctx.startActivity(intent);
    }

    private Post post;
    private PostAdapter adapter;
    private RecyclerView list;
    private long replyToComment = 0;
    private String replyToName = "";
    private final AtomicLong commentRequestGeneration = new AtomicLong();
    private long activitySession;
    private final Runnable sessionListener = this::closeForChangedSession;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        activitySession = com.vktea.auth.Session.generation();
        com.vktea.auth.Session.addChangeListener(sessionListener);
        setContentView(com.vktea.ui.AppearanceSettings.isStyleB(this)
                ? R.layout.activity_post_style_b : R.layout.activity_post);

        post = currentPost;
        if (post != null && getIntent().hasExtra("post_session_generation")
                && getIntent().getLongExtra("post_session_generation", -1) != activitySession) {
            if (currentPost == post) currentPost = null;
            post = null;
            finish();
            return;
        }
        if (post == null) {
            long ownerId = getIntent().getLongExtra("owner_id", 0);
            long postId = getIntent().getLongExtra("post_id", 0);
            if (ownerId != 0 && postId != 0) {
                loadPost(ownerId, postId);
            } else {
                finish();
                return;
            }
        }

        androidx.appcompat.widget.Toolbar toolbar = findViewById(R.id.post_toolbar);
        toolbar.setTitle(R.string.post_title);
        setSupportActionBar(toolbar);
        if (getSupportActionBar() != null) {
            getSupportActionBar().setDisplayHomeAsUpEnabled(true);
        }
        toolbar.setNavigationOnClickListener(v -> finish());

        list = findViewById(R.id.post_list);
        list.setLayoutManager(new LinearLayoutManager(this));
        adapter = new PostAdapter();
        list.setAdapter(adapter);
        com.vktea.util.RecyclerSteady.steady(list);

        View send = findViewById(R.id.post_send);
        EditText input = findViewById(R.id.post_input);
        send.setOnClickListener(v -> {
            if (!ensureCurrentSession()) return;
            String text = input.getText().toString().trim();
            if (text.isEmpty()) {
                return;
            }
            input.setText("");
            sendComment(text);
        });

        if (post != null) loadComments();
    }

    @Override protected void onResume() {
        super.onResume();
        ensureCurrentSession();
    }

    @Override protected void onDestroy() {
        com.vktea.auth.Session.removeChangeListener(sessionListener);
        commentRequestGeneration.incrementAndGet();
        super.onDestroy();
    }

    @Override public boolean dispatchTouchEvent(android.view.MotionEvent event) {
        return !ensureCurrentSession() || super.dispatchTouchEvent(event);
    }

    private boolean ensureCurrentSession() {
        if (activitySession == com.vktea.auth.Session.generation()) return true;
        closeForChangedSession();
        return false;
    }

    private void closeForChangedSession() {
        if (activitySession == com.vktea.auth.Session.generation()) return;
        commentRequestGeneration.incrementAndGet();
        if (currentPost == post) currentPost = null;
        post = null;
        if (list != null) list.setAdapter(null);
        EditText input = findViewById(R.id.post_input);
        if (input != null) { input.setText(""); input.setEnabled(false); }
        View send = findViewById(R.id.post_send);
        if (send != null) send.setEnabled(false);
        finish();
    }

    private String listMethod() {
        return post != null && post.likeType == Post.TYPE_PHOTO ? "photos.getComments" : "wall.getComments";
    }

    private String idParam() {
        return post != null && post.likeType == Post.TYPE_PHOTO ? "photo_id" : "post_id";
    }

    private void loadPost(long ownerId, long postId) {
        final long session = com.vktea.auth.Session.generation();
        VKApi.get(this, "wall.getById",
                "posts=" + ownerId + "_" + postId + "&extended=1&copy_history_depth=1",
                new VKApi.Callback() {
                    @Override
                    public void success(org.json.JSONObject response) {
                        try {
                            // 5.82: {"response":[...]} или {"response":{"items":[...],"profiles":[],"groups":[]}}
                            org.json.JSONArray items;
                            org.json.JSONArray profiles;
                            org.json.JSONArray groups;
                            Object resp = response == null ? null : response.opt("response");
                            if (resp instanceof org.json.JSONArray) {
                                items = (org.json.JSONArray) resp;
                                profiles = response.optJSONArray("profiles");
                                groups = response.optJSONArray("groups");
                            } else if (resp instanceof org.json.JSONObject) {
                                org.json.JSONObject obj = (org.json.JSONObject) resp;
                                items = obj.optJSONArray("items");
                                if (items == null) items = obj.optJSONArray("wall");
                                profiles = obj.optJSONArray("profiles");
                                groups = obj.optJSONArray("groups");
                            } else {
                                items = null;
                                profiles = null;
                                groups = null;
                            }
                            android.util.Log.d("VKTea", "wall.getById items="
                                    + (items == null ? "null" : String.valueOf(items.length())));
                            if (items == null || items.length() == 0) {
                                runOnUiThread(() -> {
                                    if (!isCurrentPostSession(session)) return;
                                    android.widget.Toast.makeText(PostActivity.this,
                                            "Запись недоступна", android.widget.Toast.LENGTH_SHORT).show();
                                    finish();
                                });
                                return;
                            }
                            org.json.JSONObject item = items.getJSONObject(0);
                            java.util.Map<Long, String[]> sources = new java.util.HashMap<>();
                            if (profiles != null) {
                                for (int i = 0; i < profiles.length(); i++) {
                                    org.json.JSONObject p = profiles.getJSONObject(i);
                                    sources.put(p.getLong("id"), new String[]{
                                            p.optString("first_name") + " " + p.optString("last_name"),
                                            p.optString("photo_100", "")});
                                }
                            }
                            if (groups != null) {
                                for (int i = 0; i < groups.length(); i++) {
                                    org.json.JSONObject g = groups.getJSONObject(i);
                                    sources.put(-g.getLong("id"), new String[]{
                                            g.optString("name"), g.optString("photo_100", "")});
                                }
                            }

                            long fromId = item.optLong("from_id", ownerId);
                            String[] src = sources.containsKey(fromId) ? sources.get(fromId)
                                    : new String[]{"", ""};
                            java.util.List<String> photoUrls = new java.util.ArrayList<>();
                            org.json.JSONArray attachments = item.optJSONArray("attachments");
                            if (attachments != null) {
                                for (int a = 0; a < attachments.length() && photoUrls.size() < 10; a++) {
                                    org.json.JSONObject att = attachments.getJSONObject(a);
                                    if ("photo".equals(att.optString("type"))) {
                                        String url = att.getJSONObject("photo").optString("photo_604", "");
                                        if (url == null || url.isEmpty()) {
                                            org.json.JSONArray sizes = att.getJSONObject("photo").optJSONArray("sizes");
                                            if (sizes != null && sizes.length() > 0) {
                                                url = sizes.optJSONObject(sizes.length() - 1).optString("url", "");
                                            }
                                        }
                                        if (url != null) {
                                            url = url.replaceAll("&cs=\\d+x\\d+", "");
                                        }
                                        if (url != null && !url.isEmpty()) {
                                            photoUrls.add(url);
                                        }
                                    }
                                }
                            }
                            org.json.JSONObject likes = item.optJSONObject("likes");
                            org.json.JSONObject comments = item.optJSONObject("comments");
                            org.json.JSONObject reposts = item.optJSONObject("reposts");
                            org.json.JSONObject views = item.optJSONObject("views");

                            Post loaded = new Post(fromId, src[0], src[1],
                                    item.optString("text", ""), item.optLong("date", 0), photoUrls,
                                    likes != null ? likes.optInt("count", 0) : 0,
                                    comments != null ? comments.optInt("count", 0) : 0,
                                    reposts != null ? reposts.optInt("count", 0) : 0,
                                    views != null ? views.optInt("count", 0) : 0,
                                    likes != null && likes.optInt("user_likes", 0) == 1,
                                    Post.TYPE_POST, ownerId, postId);

                            org.json.JSONArray copyHistory = item.optJSONArray("copy_history");
                            if (copyHistory != null && copyHistory.length() > 0) {
                                org.json.JSONObject orig = copyHistory.getJSONObject(0);
                                long origFrom = orig.optLong("from_id", orig.optLong("owner_id", 0));
                                String[] origSrc = sources.containsKey(origFrom) ? sources.get(origFrom)
                                        : new String[]{"", ""};
                                loaded.repostAuthorName = origSrc[0];
                                loaded.repostAuthorPhoto = origSrc[1];
                                loaded.repostDate = orig.optLong("date", 0);
                                loaded.repostText = orig.optString("text", "");
                                loaded.repostOwnerId = orig.optLong("owner_id", origFrom);
                                loaded.repostPostId = orig.optLong("id", 0);
                            }

                            runOnUiThread(() -> {
                                if (!isCurrentPostSession(session)) return;
                                int previousCount = adapter == null ? 0 : adapter.getItemCount();
                                post = loaded;
                                if (adapter != null) {
                                    if (previousCount == 0) adapter.notifyItemRangeInserted(0, adapter.getItemCount());
                                    else adapter.notifyItemChanged(0);
                                }
                                loadComments();
                            });
                        } catch (Exception e) {
                            android.util.Log.e("VKTea", "loadPost failed", e);
                            runOnUiThread(() -> {
                                if (!isCurrentPostSession(session)) return;
                                android.widget.Toast.makeText(PostActivity.this,
                                        "Не удалось загрузить запись", android.widget.Toast.LENGTH_SHORT).show();
                                finish();
                            });
                        }
                    }

                    @Override
                    public void error(Exception e) {
                        android.util.Log.e("VKTea", "wall.getById request failed", e);
                        runOnUiThread(() -> {
                            if (!isCurrentPostSession(session)) return;
                            android.widget.Toast.makeText(PostActivity.this,
                                    "Не удалось загрузить запись", android.widget.Toast.LENGTH_SHORT).show();
                            finish();
                        });
                    }
                });
    }

    private boolean isCurrentPostSession(long session) {
        return session == com.vktea.auth.Session.generation() && !isFinishing() && !isDestroyed();
    }

    private void loadComments() {
        final long request = commentRequestGeneration.incrementAndGet();
        final long session = com.vktea.auth.Session.generation();
        final Post requestedPost = post;
        requestComments(new VKApi.Callback() {
            @Override
            public void success(JSONObject response) {
                applyComments(response, request, session, requestedPost);
            }

            @Override
            public void error(Exception e) {
                runOnUiThread(() -> {
                    if (isCurrentCommentsRequest(request, session, requestedPost)
                            && getIntent().getLongExtra("target_comment_id", 0) > 0) {
                        Toast.makeText(PostActivity.this, R.string.post_target_comment_unavailable,
                                Toast.LENGTH_LONG).show();
                    }
                });
            }
        });
    }

    protected void requestComments(VKApi.Callback callback) {
        long target = getIntent().getLongExtra("target_comment_id", 0);
        // thread_items_count VK принимает только с версии 5.91, поэтому комментарии читаются на 5.131.
        VKApi.get(this, listMethod(), commentsRequestParams(post, target), callback, "5.131");
    }

    static String commentsRequestParams(Post post, long target) {
        boolean photo = post.likeType == Post.TYPE_PHOTO;
        // Поля нужны для имён и аватаров авторов: без них VK возвращает профили пустыми.
        return "owner_id=" + post.likeOwnerId + "&" + (photo ? "photo_id" : "post_id") + "=" + post.likeItemId
                        + "&need_likes=1&count=50&extended=1&sort=asc"
                        + "&fields=photo_100,photo_50,first_name,last_name,name"
                        + (!photo ? "&thread_items_count=10" : "")
                        + (target > 0 && !photo ? "&start_comment_id=" + target : "");
    }

    private boolean isCurrentCommentsRequest(long request, long session, Post requestedPost) {
        return request == commentRequestGeneration.get()
                && session == com.vktea.auth.Session.generation() && post == requestedPost
                && !isFinishing() && !isDestroyed();
    }

    private void applyComments(JSONObject response, long request, long session, Post requestedPost) {
        try {
            List<Comment> comments = parseComments(response);
            runOnUiThread(() -> {
                if (!isCurrentCommentsRequest(request, session, requestedPost)) return;
                adapter.setComments(comments);
                long target = getIntent().getLongExtra("target_comment_id", 0);
                int position = commentPosition(comments, target);
                if (position >= 0) list.scrollToPosition(position);
                else {
                    if (target > 0) Toast.makeText(this, R.string.post_target_comment_unavailable,
                            Toast.LENGTH_LONG).show();
                    else if (!comments.isEmpty()) list.scrollToPosition(comments.size());
                }
            });
        } catch (Exception ignored) {
            runOnUiThread(() -> {
                if (isCurrentCommentsRequest(request, session, requestedPost)
                        && getIntent().getLongExtra("target_comment_id", 0) > 0) {
                    Toast.makeText(PostActivity.this, R.string.post_target_comment_unavailable,
                            Toast.LENGTH_LONG).show();
                }
            });
        }
    }

    static int commentPosition(List<Comment> comments, long target) {
        if (target <= 0) return -1;
        for (int i = 0; i < comments.size(); i++) {
            if (comments.get(i).id == target) return i + 1; // first row is the post
        }
        return -1;
    }

    static List<Comment> parseComments(JSONObject response) throws JSONException {
        JSONObject data = response.getJSONObject("response");
        Map<Long, String[]> profiles = new HashMap<>();
        JSONArray parr = data.optJSONArray("profiles");
        if (parr == null) parr = response.optJSONArray("profiles");
        if (parr != null) {
            for (int i = 0; i < parr.length(); i++) {
                JSONObject p = parr.getJSONObject(i);
                profiles.put(p.getLong("id"), new String[]{
                        p.optString("first_name") + " " + p.optString("last_name"),
                        p.optString("photo_100", p.optString("photo_50", ""))});
            }
        }
        JSONArray garr = data.optJSONArray("groups");
        if (garr == null) garr = response.optJSONArray("groups");
        if (garr != null) {
            for (int i = 0; i < garr.length(); i++) {
                JSONObject g = garr.getJSONObject(i);
                profiles.put(-g.getLong("id"), new String[]{
                        g.optString("name"), g.optString("photo_100", "")});
            }
        }
        List<Comment> comments = new ArrayList<>();
        Set<Long> seen = new HashSet<>();
        JSONArray items = data.getJSONArray("items");
        for (int i = 0; i < items.length(); i++) {
            JSONObject parent = items.optJSONObject(i);
            if (parent == null) continue;
            int parentIndex = comments.size();
            addComment(comments, seen, profiles, parent, false);
            if (comments.size() == parentIndex) continue;
            JSONObject thread = parent.optJSONObject("thread");
            JSONArray replies = thread == null ? null : thread.optJSONArray("items");
            int beforeReplies = comments.size();
            if (replies != null) {
                for (int j = 0; j < replies.length(); j++) {
                    JSONObject reply = replies.optJSONObject(j);
                    if (reply != null) addComment(comments, seen, profiles, reply, true);
                }
            }
            Comment parentComment = comments.get(parentIndex);
            parentComment.totalReplies = thread == null ? 0 : Math.max(0, thread.optInt("count", 0));
            parentComment.shownReplies = comments.size() - beforeReplies;
        }
        return comments;
    }

    private static void addComment(List<Comment> comments, Set<Long> seen,
                                   Map<Long, String[]> profiles, JSONObject json, boolean nested) {
        long id = json.optLong("id", 0);
        if (id <= 0 || !seen.add(id)) return;
        long fromId = json.optLong("from_id", 0);
        String[] src = profiles.containsKey(fromId) ? profiles.get(fromId) : new String[]{"", ""};
        JSONObject likes = json.optJSONObject("likes");
        Comment comment = new Comment(id, fromId, src[0], src[1], json.optString("text", ""),
                json.optLong("date", 0), likes == null ? 0 : likes.optInt("count", 0),
                likes != null && likes.optInt("user_likes", 0) == 1, nested);
        JSONArray attachments = json.optJSONArray("attachments");
        comment.hasAttachments = attachments != null && attachments.length() > 0;
        if (attachments != null) {
            StringBuilder types = new StringBuilder();
            for (int index = 0; index < attachments.length() && comment.media.size() < 4; index++) {
                JSONObject attachment = attachments.optJSONObject(index);
                if (types.length() > 0) types.append(',');
                types.append(attachment == null ? "null" : attachment.optString("type", "?"));
                String url = commentMediaUrl(attachment);
                if (url != null) comment.media.add(url);
            }
            android.util.Log.d("VKTea", "comments attachments " + types + " -> " + comment.media.size());
        }
        comments.add(comment);
    }

    /** Картинка из комментария: снимок или гифка-документ; для остальных вложений null. */
    static String commentMediaUrl(JSONObject attachment) {
        if (attachment == null) return null;
        String type = attachment.optString("type", "");
        JSONObject photo = attachment.optJSONObject("photo");
        if ("photo".equals(type) && photo != null) {
            String best = "";
            long area = 0;
            JSONArray sizes = photo.optJSONArray("sizes");
            if (sizes != null) {
                for (int index = 0; index < sizes.length(); index++) {
                    JSONObject size = sizes.optJSONObject(index);
                    if (size == null) continue;
                    // Адрес и размеры называются url/w/h, а в старых ответах src/width/height.
                    long width = size.optLong("w", size.optLong("width", 0));
                    long height = size.optLong("h", size.optLong("height", 0));
                    long current = width * height;
                    String url = size.optString("url", size.optString("src", ""));
                    if (!url.isEmpty() && current >= area) {
                        area = current;
                        best = url;
                    }
                }
            }
            if (best.isEmpty()) best = photo.optString("photo_604", photo.optString("photo_130", ""));
            return best.isEmpty() ? null : best;
        }
        JSONObject doc = attachment.optJSONObject("doc");
        if ("doc".equals(type) && doc != null && "gif".equals(doc.optString("ext", ""))) {
            String url = doc.optString("url", "");
            return url.isEmpty() ? null : url;
        }
        // Стикер в комментарии: набор копий разного размера, берём самую крупную.
        JSONObject sticker = attachment.optJSONObject("sticker");
        if ("sticker".equals(type) && sticker != null) {
            String url = largestImage(sticker.optJSONArray("images"));
            return url != null ? url : largestImage(sticker.optJSONArray("images_with_background"));
        }
        // Видеозапись: первый кадр, по нажатию открывается как картинка-заглушка.
        JSONObject video = attachment.optJSONObject("video");
        if ("video".equals(type) && video != null) {
            JSONArray frames = video.optJSONArray("first_frame");
            if (frames != null) return largestImage(frames);
            String frame = video.optString("photo_320", video.optString("photo_130", ""));
            return frame.isEmpty() ? null : frame;
        }
        return null;
    }

    /** @return адрес самой крупной картинки из списка {url, width, height}. */
    private static String largestImage(JSONArray images) {
        String best = null;
        long area = 0;
        if (images == null) return null;
        for (int index = 0; index < images.length(); index++) {
            JSONObject image = images.optJSONObject(index);
            if (image == null) continue;
            long current = image.optLong("width", image.optLong("w", 0)) * image.optLong("height", image.optLong("h", 0));
            String url = image.optString("url", image.optString("src", ""));
            if (!url.isEmpty() && current >= area) {
                area = current;
                best = url;
            }
        }
        return best;
    }

    static String commentLikeParams(Post post, long commentId) {
        String type = post.likeType == Post.TYPE_PHOTO ? "photo_comment" : "comment";
        return "type=" + type + "&owner_id=" + post.likeOwnerId + "&item_id=" + commentId;
    }

    private void sendComment(String text) {
        if (!ensureCurrentSession()) return;
        final long session = activitySession;
        String method = post.likeType == Post.TYPE_PHOTO ? "photos.createComment" : "wall.createComment";
        VKApi.get(this, method,
                "owner_id=" + post.likeOwnerId + "&" + idParam() + "=" + post.likeItemId
                        + (replyToComment > 0 ? "&reply_to_comment=" + replyToComment : "")
                        + "&message=" + urlEncode(text),
                new VKApi.Callback() {
                    @Override
                    public void success(JSONObject response) {
                        runOnUiThread(() -> {
                            if (!isCurrentPostSession(session)) return;
                            replyToComment = 0;
                            replyToName = "";
                            loadComments();
                        });
                    }

                    @Override
                    public void error(Exception e) {
                        runOnUiThread(() -> {
                            if (isCurrentPostSession(session)) Toast.makeText(PostActivity.this,
                                    R.string.send_failed, Toast.LENGTH_SHORT).show();
                        });
                    }
                });
    }

    private static String urlEncode(String s) {
        try {
            return URLEncoder.encode(s, "UTF-8");
        } catch (Exception e) {
            return s;
        }
    }

    static class Comment {
        final long id;
        final long fromId;
        final String author;
        final String avatar;
        final String text;
        final long date;
        int likes;
        boolean liked;
        final boolean nested;
        boolean hasAttachments;
        /** Снимки и гифки комментария в порядке вложений. */
        final List<String> media = new ArrayList<>();
        int totalReplies, shownReplies;

        Comment(long id, long fromId, String author, String avatar, String text,
                long date, int likes, boolean liked) {
            this(id, fromId, author, avatar, text, date, likes, liked, false);
        }

        Comment(long id, long fromId, String author, String avatar, String text,
                long date, int likes, boolean liked, boolean nested) {
            this.id = id;
            this.fromId = fromId;
            this.author = author;
            this.avatar = avatar;
            this.text = text;
            this.date = date;
            this.likes = likes;
            this.liked = liked;
            this.nested = nested;
        }
    }

    class PostAdapter extends RecyclerView.Adapter<RecyclerView.ViewHolder> {

        private static final int TYPE_POST = 0;
        private static final int TYPE_COMMENT = 1;

        private final List<Comment> comments = new ArrayList<>();

        void setComments(List<Comment> newComments) {
            int previous = comments.size();
            comments.clear();
            comments.addAll(newComments);
            if (post == null) return;
            int common = Math.min(previous, comments.size());
            if (common > 0) notifyItemRangeChanged(1, common);
            if (previous > common) notifyItemRangeRemoved(1 + common, previous - common);
            if (comments.size() > common) notifyItemRangeInserted(1 + common, comments.size() - common);
        }

        @NonNull
        @Override
        public RecyclerView.ViewHolder onCreateViewHolder(@NonNull ViewGroup parent, int viewType) {
            LayoutInflater inflater = LayoutInflater.from(parent.getContext());
            if (viewType == TYPE_POST) {
                View card = inflater.inflate(R.layout.item_post, parent, false);
                StyleBPostCard.apply(card);
                return new PostCardHolder(card);
            }
            return new CommentHolder(inflater.inflate(com.vktea.ui.AppearanceSettings.isStyleB(parent.getContext())
                    ? R.layout.item_comment_style_b : R.layout.item_comment, parent, false));
        }

        @Override
        public void onBindViewHolder(@NonNull RecyclerView.ViewHolder holder, int position) {
            if (holder instanceof PostCardHolder) {
                bindPostCard((PostCardHolder) holder);
            } else {
                Comment c = comments.get(position - 1);
                CommentHolder ch = (CommentHolder) holder;
                int indent = c.nested ? Math.round(32 * ch.itemView.getResources().getDisplayMetrics().density) : 0;
                ch.itemView.setPaddingRelative(ch.paddingStart + indent, ch.paddingTop,
                        ch.paddingEnd, ch.paddingBottom);
                ch.author.setText(c.author);
                bindCommentMedia(ch, c);
                // Строка без текста, но с картинкой не подписывается «Вложение»: картинка видна сама.
                String commentText = c.text.trim().isEmpty() && c.hasAttachments && c.media.isEmpty()
                        ? getString(R.string.chat_attachment_unknown) : c.text;
                ch.text.setVisibility(commentText.trim().isEmpty() ? View.GONE : View.VISIBLE);
                ch.text.setText(VkTextUtils.parse(commentText,
                        com.vktea.util.VkTextUtils.linkColor(ch.text.getContext()),
                        url -> { if (ensureCurrentSession()) com.vktea.util.Links.open(PostActivity.this, url); }));
                ch.text.setMovementMethod(LinkMovementMethod.getInstance());
                boolean incomplete = c.totalReplies > c.shownReplies;
                ch.threadSummary.setVisibility(incomplete ? View.VISIBLE : View.GONE);
                ch.threadSummary.setText(incomplete
                        ? getString(R.string.post_thread_partial, c.shownReplies, c.totalReplies) : "");
                ch.time.setText(RuDate.format(c.date));
                ch.likes.setText(c.likes > 0 ? FeedAdapter.formatCount(c.likes) : "");
                int color = com.vktea.ui.TeaColors.get(ch.likes.getContext(),
                        c.liked ? R.color.vk_blue : R.color.post_icons);
                ch.likes.setTextColor(color);
                androidx.core.widget.TextViewCompat.setCompoundDrawableTintList(ch.likes, android.content.res.ColorStateList.valueOf(color));
                ch.likes.setOnClickListener(v -> toggleCommentLike(c, ch));
                ch.itemView.setOnClickListener(v -> {
                    if (!ensureCurrentSession()) return;
                    replyToComment = c.id;
                    replyToName = c.author;
                    EditText input = findViewById(R.id.post_input);
                    input.setText(getString(R.string.post_reply_mention, c.author.split(" ")[0], input.getText().toString()));
                    input.requestFocus();
                });
                if (!c.avatar.isEmpty()) {
                    Glide.with(ch.avatar).load(c.avatar)
                            .apply(RequestOptions.circleCropTransform())
                            .into(ch.avatar);
                } else {
                    Glide.with(ch.avatar).clear(ch.avatar);
                    ch.avatar.setImageDrawable(null);
                }
            }
        }

        private void toggleCommentLike(Comment c, CommentHolder ch) {
            if (!ensureCurrentSession()) return;
            final long session = activitySession;
            VKApi.get(PostActivity.this, c.liked ? "likes.delete" : "likes.add",
                    commentLikeParams(post, c.id),
                    new VKApi.Callback() {
                        @Override
                        public void success(JSONObject response) {
                            runOnUiThread(() -> {
                                if (!isCurrentPostSession(session)) return;
                                int position = comments.indexOf(c);
                                if (position < 0) return;
                                c.liked = !c.liked;
                                c.likes += c.liked ? 1 : -1;
                                notifyItemChanged(position + 1);
                            });
                        }

                        @Override
                        public void error(Exception e) {
                            runOnUiThread(() -> {
                                if (isCurrentPostSession(session)) Toast.makeText(PostActivity.this,
                                        R.string.action_failed, Toast.LENGTH_SHORT).show();
                            });
                        }
                    });
        }

        private void bindPostCard(PostCardHolder holder) {
            int linkColor = com.vktea.util.VkTextUtils.linkColor(PostActivity.this);
            holder.name.setText(post.sourceName);
            holder.time.setText(RuDate.format(post.date));

            holder.text.setText(VkTextUtils.parse(post.text, linkColor,
                    url -> { if (ensureCurrentSession()) com.vktea.util.Links.open(PostActivity.this, url); }));
            holder.text.setMovementMethod(LinkMovementMethod.getInstance());
            holder.text.setMaxLines(Integer.MAX_VALUE);
            holder.text.setOnClickListener(null);
            holder.more.setVisibility(View.GONE);
            holder.itemView.setOnClickListener(null);
            holder.header.setOnClickListener(null);

            PostPhotosRenderer.render(holder.photoContainer, post.photoUrls, post.photoDetails);
            PostPhotosRenderer.render(holder.repostPhotos, post.repostPhotos, post.repostPhotoDetails);

            if (post.isRepost()) {
                holder.repostBlock.setVisibility(View.VISIBLE);
                holder.repostName.setText(post.repostAuthorName);
                holder.repostTime.setText(RuDate.format(post.repostDate));
                holder.repostText.setText(VkTextUtils.parse(post.repostText, linkColor,
                        url -> { if (ensureCurrentSession()) com.vktea.util.Links.open(PostActivity.this, url); }));
                holder.repostText.setMovementMethod(LinkMovementMethod.getInstance());
                if (post.repostAuthorPhoto != null && !post.repostAuthorPhoto.isEmpty()) {
                    Glide.with(holder.repostAvatar).load(post.repostAuthorPhoto)
                            .apply(RequestOptions.circleCropTransform())
                            .into(holder.repostAvatar);
                }
            } else {
                holder.repostBlock.setVisibility(View.GONE);
            }

            if (post.hasVideo()) {
                holder.videoBlock.setVisibility(View.VISIBLE);
                Glide.with(holder.videoPreview).load(post.videoPreview).into(holder.videoPreview);
                holder.videoBlock.setOnClickListener(v -> {
                    if (ensureCurrentSession()) VideoPlayerActivity.start(PostActivity.this, post.videoOwner, post.videoId);
                });
            } else {
                holder.videoBlock.setVisibility(View.GONE);
            }

            if (!post.cards.isEmpty()) {
                holder.cards.setVisibility(View.VISIBLE);
                CardsRenderer.render(holder.cards, post, linkColor);
            } else {
                holder.cards.setVisibility(View.GONE);
            }

            if (post.sourcePhoto != null) {
                Glide.with(holder.avatar).load(post.sourcePhoto)
                        .apply(RequestOptions.circleCropTransform())
                        .into(holder.avatar);
            }

            int color = com.vktea.ui.TeaColors.get(PostActivity.this,
                    post.userLikes ? R.color.vk_blue : R.color.post_icons);
            holder.likes.setTextColor(color);
            androidx.core.widget.TextViewCompat.setCompoundDrawableTintList(holder.likes, android.content.res.ColorStateList.valueOf(color));
            holder.likes.setText(post.likes > 0 ? FeedAdapter.formatCount(post.likes) : "");
            holder.likes.setOnClickListener(v -> {
                if (!ensureCurrentSession()) return;
                final long session = activitySession;
                final Post likedPost = post;
                String typeStr = post.likeType == Post.TYPE_PHOTO ? "photo" : "post";
                String method = post.userLikes ? "likes.delete" : "likes.add";
                post.userLikes = !post.userLikes;
                post.likes += post.userLikes ? 1 : -1;
                notifyItemChanged(0);
                VKApi.get(PostActivity.this, method,
                        "type=" + typeStr + "&owner_id=" + post.likeOwnerId + "&item_id=" + post.likeItemId,
                        new VKApi.Callback() {
                            @Override
                            public void success(JSONObject response) {
                            }

                            @Override
                            public void error(Exception e) {
                                runOnUiThread(() -> {
                                    if (!isCurrentPostSession(session) || post != likedPost) return;
                                    post.userLikes = !post.userLikes;
                                    post.likes += post.userLikes ? 1 : -1;
                                    notifyItemChanged(0);
                                });
                            }
                        });
            });
            holder.comments.setText(post.comments > 0 ? FeedAdapter.formatCount(post.comments) : "");
            holder.reposts.setText(post.reposts > 0 ? FeedAdapter.formatCount(post.reposts) : "");
            holder.reposts.setEnabled(PostSharing.attachment(post).hasIdentity());
            holder.reposts.setOnClickListener(view -> {
                if (ensureCurrentSession()) PostSharing.open(view.getContext(), post);
            });
            holder.views.setText(post.views > 0 ? FeedAdapter.formatCount(post.views) : "");
            holder.showComments.setVisibility(View.GONE);
            boolean hasPhotos = PostPhotoBatchUi.hasPhotos(post);
            long boundSession = com.vktea.auth.Session.generation();
            holder.options.setVisibility(hasPhotos ? View.VISIBLE : View.INVISIBLE);
            holder.options.setContentDescription(hasPhotos ? getString(R.string.post_photo_actions) : null);
            holder.options.setOnClickListener(hasPhotos
                    ? view -> { if (ensureCurrentSession()) PostPhotoBatchUi.showOnly(view, post, boundSession); } : null);
        }

        @Override
        public int getItemCount() {
            return post == null ? 0 : comments.size() + 1;
        }

        @Override
        public void onViewRecycled(@NonNull RecyclerView.ViewHolder holder) {
            if (holder instanceof PostCardHolder) {
                PostCardHolder card = (PostCardHolder) holder;
                PostPhotosRenderer.render(card.photoContainer, null);
                PostPhotosRenderer.render(card.repostPhotos, null);
            }
            super.onViewRecycled(holder);
        }

        @Override
        public int getItemViewType(int position) {
            return position == 0 ? TYPE_POST : TYPE_COMMENT;
        }
    }

    static class PostCardHolder extends RecyclerView.ViewHolder {

        final ImageView avatar;
        final TextView name;
        final TextView time;
        final TextView text;
        final LinearLayout photoContainer;
        final TextView more;
        final TextView likes;
        final TextView comments;
        final TextView reposts;
        final TextView views;
        final View header;
        final View repostBlock;
        final ImageView repostAvatar;
        final TextView repostName;
        final TextView repostTime;
        final TextView repostText;
        final LinearLayout repostPhotos;
        final View videoBlock;
        final ImageView videoPreview;
        final View options;
        final TextView showComments;
        final LinearLayout cards;

        PostCardHolder(@NonNull View itemView) {
            super(itemView);
            avatar = itemView.findViewById(R.id.post_avatar);
            name = itemView.findViewById(R.id.post_name);
            time = itemView.findViewById(R.id.post_time);
            text = itemView.findViewById(R.id.post_text);
            photoContainer = itemView.findViewById(R.id.post_photos);
            more = itemView.findViewById(R.id.post_more);
            likes = itemView.findViewById(R.id.post_likes);
            comments = itemView.findViewById(R.id.post_comments);
            reposts = itemView.findViewById(R.id.post_reposts);
            views = itemView.findViewById(R.id.post_views);
            header = itemView.findViewById(R.id.post_header_btn);
            repostBlock = itemView.findViewById(R.id.post_repost);
            repostAvatar = itemView.findViewById(R.id.repost_avatar);
            repostName = itemView.findViewById(R.id.repost_name);
            repostTime = itemView.findViewById(R.id.repost_time);
            repostText = itemView.findViewById(R.id.repost_text);
            repostPhotos = itemView.findViewById(R.id.repost_photos);
            videoBlock = itemView.findViewById(R.id.post_video);
            videoPreview = itemView.findViewById(R.id.video_preview);
            options = itemView.findViewById(R.id.post_options);
            showComments = itemView.findViewById(R.id.post_show_comments);
            cards = itemView.findViewById(R.id.post_cards);
        }
    }

    static class CommentHolder extends RecyclerView.ViewHolder {

        final ImageView avatar;
        final TextView author;
        final TextView time;
        final TextView text;
        final TextView likes;
        final int paddingStart, paddingTop, paddingEnd, paddingBottom;
        final TextView threadSummary;
        final android.widget.LinearLayout media;

        CommentHolder(@NonNull View itemView) {
            super(itemView);
            paddingStart = itemView.getPaddingStart();
            paddingTop = itemView.getPaddingTop();
            paddingEnd = itemView.getPaddingEnd();
            paddingBottom = itemView.getPaddingBottom();
            avatar = itemView.findViewById(R.id.comment_avatar);
            author = itemView.findViewById(R.id.comment_author);
            time = itemView.findViewById(R.id.comment_time);
            text = itemView.findViewById(R.id.comment_text);
            likes = itemView.findViewById(R.id.comment_likes);
            threadSummary = itemView.findViewById(R.id.comment_thread_summary);
            media = itemView.findViewById(R.id.comment_media);
        }
    }

    /** Снимки и гифки из комментария показываются прямо в строке, по тапу открывается просмотр. */
    private void bindCommentMedia(CommentHolder ch, Comment c) {
        ch.media.removeAllViews();
        ch.media.setVisibility(c.media.isEmpty() ? View.GONE : View.VISIBLE);
        float density = ch.media.getResources().getDisplayMetrics().density;
        for (int index = 0; index < c.media.size(); index++) {
            android.widget.ImageView image = new android.widget.ImageView(ch.media.getContext());
            image.setAdjustViewBounds(true);
            image.setMaxWidth(Math.round(260 * density));
            image.setMaxHeight(Math.round(320 * density));
            image.setScaleType(android.widget.ImageView.ScaleType.FIT_START);
            android.widget.LinearLayout.LayoutParams params = new android.widget.LinearLayout.LayoutParams(
                    android.view.ViewGroup.LayoutParams.WRAP_CONTENT, android.view.ViewGroup.LayoutParams.WRAP_CONTENT);
            // Без растягивания на всю ширину: стикер остаётся стикером, крупное фото ограничено максимумом.
            params.topMargin = Math.round(4 * density);
            image.setLayoutParams(params);
            final int at = index;
            image.setOnClickListener(v -> {
                if (!ensureCurrentSession()) return;
                startActivity(new Intent(PostActivity.this, PhotoViewerActivity.class)
                        .putStringArrayListExtra(PhotoViewerActivity.EXTRA_PHOTOS, new ArrayList<>(c.media))
                        .putExtra(PhotoViewerActivity.EXTRA_INDEX, at));
            });
            Glide.with(image).load(c.media.get(index)).dontAnimate().into(image);
            ch.media.addView(image);
        }
    }
}
