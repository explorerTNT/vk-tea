package com.vktea.feed;

import android.view.View;

import androidx.media3.common.Player;

/** Keeps the screen awake only while the foreground video is playing or buffering to play. */
final class VideoScreenAwake implements Player.Listener {
    private final View view;
    private final Player player;
    private boolean foreground;
    private boolean closed;

    VideoScreenAwake(View view, Player player) {
        this.view = view;
        this.player = player;
        player.addListener(this);
        update();
    }

    void start() {
        if (closed) return;
        foreground = true;
        update();
    }

    void stop() {
        foreground = false;
        update();
    }

    void close() {
        if (closed) return;
        foreground = false;
        closed = true;
        view.setKeepScreenOn(false);
        player.removeListener(this);
    }

    @Override public void onIsPlayingChanged(boolean isPlaying) { update(); }
    @Override public void onPlaybackStateChanged(int state) { update(); }
    @Override public void onPlayWhenReadyChanged(boolean playWhenReady, int reason) { update(); }

    private void update() {
        if (closed) {
            view.setKeepScreenOn(false);
            return;
        }
        boolean active = player.isPlaying()
                || player.getPlayWhenReady() && player.getPlaybackState() == Player.STATE_BUFFERING;
        view.setKeepScreenOn(foreground && active);
    }
}
