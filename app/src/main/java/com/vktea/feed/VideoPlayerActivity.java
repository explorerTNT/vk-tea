package com.vktea.feed;

import android.content.Intent;
import android.net.Uri;
import android.os.Bundle;
import android.content.res.Configuration;
import android.view.View;
import android.widget.LinearLayout;
import android.widget.TextView;

import androidx.annotation.OptIn;
import androidx.media3.common.MediaItem;
import androidx.media3.common.util.UnstableApi;
import androidx.media3.exoplayer.ExoPlayer;
import androidx.media3.ui.PlayerView;

import com.google.android.material.progressindicator.CircularProgressIndicator;
import com.vktea.R;
import com.vktea.api.VKApi;

import org.json.JSONArray;
import org.json.JSONObject;

public class VideoPlayerActivity extends com.vktea.ui.TeaActivity {

    public static final String EXTRA_TITLE = "video_title";
    public static final String EXTRA_VIEWS = "video_views";

    public static void start(android.content.Context ctx, long ownerId, long videoId) {
        ctx.startActivity(new Intent(ctx, VideoPlayerActivity.class)
                .putExtra("owner_id", ownerId)
                .putExtra("video_id", videoId));
    }

    private long ownerId;
    private long videoId;
    private ExoPlayer player;
    private PlayerView playerView;
    private VideoScreenAwake screenAwake;
    private CircularProgressIndicator progress;
    private View styleBPage;
    private String videoTitle = "", videoDescription = "";
    private long videoViews, videoDate;
    private boolean fallbackStarted;

    @OptIn(markerClass = UnstableApi.class)
    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        boolean styleB = com.vktea.ui.AppearanceSettings.isStyleB(this);
        setContentView(styleB ? R.layout.activity_video_player_style_b : R.layout.activity_video_player);
        if (styleB) {
            styleBPage = findViewById(R.id.video_page_b);
            String title = getIntent().getStringExtra(EXTRA_TITLE);
            videoTitle = title == null ? "" : title.trim();
            videoViews = Math.max(0, getIntent().getLongExtra(EXTRA_VIEWS, 0));
            renderStyleBMetadata(styleBPage, videoTitle, videoViews, videoDate, videoDescription);
            findViewById(R.id.video_b_back).setOnClickListener(v -> finish());
            styleBPage.addOnLayoutChangeListener((view, left, top, right, bottom,
                                                   oldLeft, oldTop, oldRight, oldBottom) -> updateStyleBLayout());
            updateStyleBLayout();
        }

        ownerId = getIntent().getLongExtra("owner_id", 0);
        videoId = getIntent().getLongExtra("video_id", 0);

        playerView = findViewById(R.id.video_view);
        progress = findViewById(R.id.video_progress);
        if (styleB) styleBControls(playerView, progress);

        player = new ExoPlayer.Builder(this).build();
        playerView.setPlayer(player);
        screenAwake = new VideoScreenAwake(playerView, player);
        player.addListener(new androidx.media3.common.Player.Listener() {
            @Override
            public void onPlaybackStateChanged(int state) {
                if (state == androidx.media3.common.Player.STATE_READY) {
                    progress.setVisibility(android.view.View.GONE);
                } else if (state == androidx.media3.common.Player.STATE_IDLE) {
                    fallbackToWeb();
                }
            }
        });

        loadVideoUrl();
    }

    @OptIn(markerClass = UnstableApi.class)
    static void styleBControls(PlayerView playerView, CircularProgressIndicator progress) {
        int background = 0xff141119, accent = 0xffc69aff;
        playerView.setBackgroundColor(background);
        playerView.setShutterBackgroundColor(background);
        progress.setIndicatorColor(accent);
        android.view.View seek = playerView.findViewById(androidx.media3.ui.R.id.exo_progress);
        if (seek instanceof androidx.media3.ui.DefaultTimeBar) {
            androidx.media3.ui.DefaultTimeBar bar = (androidx.media3.ui.DefaultTimeBar) seek;
            bar.setPlayedColor(accent);
            bar.setScrubberColor(accent);
            bar.setBufferedColor(0xff76677f);
            bar.setUnplayedColor(0xff453c4c);
        }
    }

    private void loadVideoUrl() {
        String direct = getIntent().getStringExtra("direct_url");
        if (direct != null && !direct.isEmpty()) {
            play(direct);
            return;
        }
        String accessKey = getIntent().getStringExtra("access_key");
        String videoRef = ownerId + "_" + videoId
                + (accessKey == null || accessKey.isEmpty() ? "" : "_" + accessKey);
        VKApi.get(this, "video.get", "videos=" + Uri.encode(videoRef), new VKApi.Callback() {
            @Override
            public void success(JSONObject response) {
                String url = null;
                try {
                    JSONArray items = response.getJSONObject("response").getJSONArray("items");
                    if (items.length() > 0) {
                        JSONObject video = items.getJSONObject(0);
                        updateMetadata(video);
                        JSONObject files = video.optJSONObject("files");
                        if (files != null) {
                            String[] keys = {"mp4_1080", "mp4_720", "mp4_480", "mp4_360", "mp4_240"};
                            for (String key : keys) {
                                String u = files.optString(key, null);
                                if (u != null && !u.isEmpty()) {
                                    url = u;
                                    break;
                                }
                            }
                            if (url == null) {
                                url = files.optString("hls", null);
                            }
                        }
                    }
                } catch (Exception ignored) {
                }
                if (isFinishing() || isDestroyed() || player == null) return;
                if (url != null && !url.isEmpty()) {
                    play(url);
                } else {
                    fallbackToWeb();
                }
            }

            @Override
            public void error(Exception e) {
                if (!isFinishing() && !isDestroyed()) fallbackToWeb();
            }
        });
    }

    /** Reuses the existing player during rotation; no seek or playback state is discarded. */
    @Override public void onConfigurationChanged(Configuration configuration) {
        super.onConfigurationChanged(configuration);
        updateStyleBLayout();
        if (styleBPage != null) styleBPage.post(this::updateStyleBLayout);
    }

    private void updateStyleBLayout() {
        if (styleBPage == null) return;
        boolean landscape = getResources().getConfiguration().orientation == Configuration.ORIENTATION_LANDSCAPE;
        configureStyleBLayout(styleBPage, landscape, styleBPage.getWidth());
    }

    static void configureStyleBLayout(View page, boolean landscape, int width) {
        View toolbar = page.findViewById(R.id.video_b_toolbar);
        View info = page.findViewById(R.id.video_b_info_scroll);
        View video = page.findViewById(R.id.video_b_player_container);
        toolbar.setVisibility(landscape ? View.GONE : View.VISIBLE);
        info.setVisibility(landscape ? View.GONE : View.VISIBLE);
        LinearLayout.LayoutParams params = (LinearLayout.LayoutParams) video.getLayoutParams();
        int height = landscape ? 0 : width > 0 ? Math.max(1, Math.round(width * 9f / 16f)) : params.height;
        float weight = landscape ? 1f : 0f;
        if (params.height != height || params.weight != weight) {
            params.height = height;
            params.weight = weight;
            video.setLayoutParams(params);
        }
    }

    private void updateMetadata(JSONObject video) {
        if (styleBPage == null || isFinishing() || isDestroyed()) return;
        Object rawTitle = video.opt("title"), rawDescription = video.opt("description");
        String title = rawTitle instanceof String ? ((String) rawTitle).trim() : "";
        String description = rawDescription instanceof String ? ((String) rawDescription).trim() : "";
        if (!title.isEmpty()) videoTitle = title;
        if (!description.isEmpty()) videoDescription = description;
        long views = video.optLong("views", video.optLong("views_count", 0));
        if (views > 0) videoViews = views;
        long date = video.optLong("date", 0);
        if (date > 0) videoDate = date;
        renderStyleBMetadata(styleBPage, videoTitle, videoViews, videoDate, videoDescription);
    }

    static void renderStyleBMetadata(View page, String title, long views, long date, String description) {
        TextView heading = page.findViewById(R.id.video_b_title);
        String safeTitle = title == null ? "" : title.trim();
        heading.setText(safeTitle.isEmpty() ? page.getContext().getString(R.string.list_videos) : safeTitle);
        TextView meta = page.findViewById(R.id.video_b_meta);
        String viewsText = views > 0 ? page.getContext().getString(R.string.videos_views, java.text.NumberFormat.getIntegerInstance().format(views)) : "";
        String dateText = date > 0 ? com.vktea.util.RuDate.format(Math.min(date, Long.MAX_VALUE / 1000)) : "";
        String metaText = viewsText.isEmpty() ? dateText : dateText.isEmpty() ? viewsText : viewsText + " · " + dateText;
        meta.setText(metaText);
        meta.setVisibility(metaText.isEmpty() ? View.GONE : View.VISIBLE);
        TextView detail = page.findViewById(R.id.video_b_description);
        String safeDescription = description == null ? "" : description.trim();
        detail.setText(safeDescription);
        detail.setVisibility(safeDescription.isEmpty() ? View.GONE : View.VISIBLE);
    }

    private void play(String url) {
        MediaItem item = MediaItem.fromUri(Uri.parse(url));
        player.setMediaItem(item);
        player.prepare();
        player.setPlayWhenReady(true);
    }

    private void fallbackToWeb() {
        runOnUiThread(() -> {
            if (fallbackStarted || isFinishing() || isDestroyed()) return;
            fallbackStarted = true;
            startActivity(new Intent(this, com.vktea.auth.AuthWebViewActivity.class)
                    .setData(Uri.parse("https://m.vk.com/video" + ownerId + "_" + videoId)));
            finish();
        });
    }

    @Override
    protected void onStart() {
        super.onStart();
        if (screenAwake != null) screenAwake.start();
    }

    @Override
    protected void onStop() {
        if (screenAwake != null) screenAwake.stop();
        super.onStop();
        if (player != null) {
            player.pause();
        }
    }

    @Override
    protected void onDestroy() {
        if (screenAwake != null) {
            screenAwake.close();
            screenAwake = null;
        }
        super.onDestroy();
        if (player != null) {
            player.release();
            player = null;
        }
    }
}
