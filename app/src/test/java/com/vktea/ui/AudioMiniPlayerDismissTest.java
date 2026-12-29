package com.vktea.ui;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import android.content.Context;
import android.content.SharedPreferences;
import android.os.Looper;
import android.os.SystemClock;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewConfiguration;
import android.view.ViewGroup;
import android.widget.FrameLayout;

import androidx.appcompat.app.AppCompatActivity;
import androidx.core.view.accessibility.AccessibilityNodeInfoCompat.AccessibilityActionCompat;
import androidx.media3.common.MediaItem;

import com.vktea.ui.AudioListUiTest.RecordingPlayer;

import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.Robolectric;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.android.controller.ActivityController;
import org.robolectric.annotation.Config;
import org.robolectric.annotation.LooperMode;

/** Свайп вниз скрывает мини-плеер только в современной теме и только до следующего запуска музыки. */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 28)
@LooperMode(LooperMode.Mode.PAUSED)
public class AudioMiniPlayerDismissTest {
    private static final long BASE = SystemClock.uptimeMillis();
    private SharedPreferences appearance;
    private boolean previousStyle;
    private ActivityController<AppCompatActivity> controller;
    private AppCompatActivity activity;
    private AudioMiniPlayerView mini;
    private RecordingPlayer player;
    private int hides, restores;

    @Before public void prepareTheHostAndThePlayer() {
        Context app = RuntimeEnvironment.getApplication();
        appearance = app.getSharedPreferences("appearance", Context.MODE_PRIVATE);
        previousStyle = appearance.getBoolean("style_b", false);
        controller = Robolectric.buildActivity(AppCompatActivity.class).setup();
        activity = controller.get();
        player = new RecordingPlayer();
        player.items.add(MediaItem.fromUri("https://example.invalid/track.mp3"));
        player.playWhenReady = true;
    }

    @After public void restoreTheTheme() {
        controller.close();
        appearance.edit().putBoolean("style_b", previousStyle).commit();
    }

    private void bar(boolean modern) {
        appearance.edit().putBoolean("style_b", modern).commit();
        mini = new AudioMiniPlayerView(activity, null);
        mini.motion = new AudioMiniPlayerView.Motion() {
            @Override public void hide(View view, Runnable end) { hides++; end.run(); }
            @Override public void restore(View view) { restores++; view.setTranslationY(0f); }
        };
        FrameLayout content = activity.findViewById(android.R.id.content);
        content.addView(mini, new ViewGroup.LayoutParams(1080, ViewGroup.LayoutParams.WRAP_CONTENT));
        int width = View.MeasureSpec.makeMeasureSpec(1080, View.MeasureSpec.EXACTLY);
        int height = View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED);
        mini.measure(width, height);
        mini.layout(0, 0, 1080, mini.getMeasuredHeight());
        assertTrue(mini.getHeight() > 0);
        mini.attach(player.player);
    }

    private void send(int action, float x, float y, long offset) {
        MotionEvent event = MotionEvent.obtain(BASE, BASE + offset, action, x, y, 0);
        mini.dispatchTouchEvent(event);
        event.recycle();
    }

    /** Палец идёт от y=100 на distance пикселей вниз (или вверх), не спеша. */
    private void swipe(boolean down, float distance) {
        float sign = down ? 1f : -1f;
        int slop = ViewConfiguration.get(activity).getScaledTouchSlop();
        send(MotionEvent.ACTION_DOWN, 540, 100, 0);
        send(MotionEvent.ACTION_MOVE, 541, 100 + sign * (slop + 2), 200);
        send(MotionEvent.ACTION_MOVE, 543, 100 + sign * distance, 400);
        send(MotionEvent.ACTION_UP, 543, 100 + sign * distance, 450);
    }

    @Test public void aSwipeDownHidesTheBarPausesTheTrackAndPlaybackBringsItBack() {
        bar(true);
        assertEquals(View.VISIBLE, mini.getVisibility());

        swipe(true, mini.getHeight());

        assertEquals(1, hides);
        assertEquals(0, restores);
        assertEquals(View.GONE, mini.getVisibility());
        assertFalse(player.playWhenReady);
        assertEquals(1, player.items.size());

        mini.render(player.player);
        assertEquals(View.GONE, mini.getVisibility());
        player.playWhenReady = true;
        mini.render(player.player);
        assertEquals(View.VISIBLE, mini.getVisibility());
    }

    @Test public void aShortDragSpringsBack() {
        bar(true);

        swipe(true, 20);

        assertEquals(0, hides);
        assertEquals(1, restores);
        assertEquals(0f, mini.getTranslationY(), 0f);
        assertEquals(View.VISIBLE, mini.getVisibility());
        assertTrue(player.playWhenReady);
    }

    @Test public void theClassicThemeKeepsTheBarAsInCoffee() {
        bar(false);
        assertEquals(View.VISIBLE, mini.getVisibility());

        swipe(true, mini.getHeight());

        assertEquals(0, hides);
        assertEquals(View.VISIBLE, mini.getVisibility());
        assertTrue(player.playWhenReady);
    }

    @Test public void aSwipeUpAndHorizontalDragsNeverTakeTheBar() {
        bar(true);

        swipe(false, mini.getHeight());

        assertEquals(0, hides);
        assertEquals(0, restores);
        assertEquals(View.VISIBLE, mini.getVisibility());
        assertTrue(player.playWhenReady);
    }

    @Test public void theAccessibilityActionHidesTheBarToo() {
        bar(true);

        assertTrue(mini.performAccessibilityAction(AccessibilityActionCompat.ACTION_DISMISS.getId(), null));

        assertEquals(1, hides);
        assertEquals(View.GONE, mini.getVisibility());
        assertFalse(player.playWhenReady);
    }

    @Test public void aDismissBeforeTheServiceAnswersPausesOnConnect() {
        appearance.edit().putBoolean("style_b", true).commit();
        mini = new AudioMiniPlayerView(activity, null);
        mini.motion = new AudioMiniPlayerView.Motion() {
            @Override public void hide(View view, Runnable end) { hides++; end.run(); }
            @Override public void restore(View view) { restores++; }
        };

        mini.dismiss();
        assertTrue(player.playWhenReady);
        mini.attach(player.player);

        assertEquals(1, hides);
        assertFalse(player.playWhenReady);
        assertEquals(View.GONE, mini.getVisibility());
    }
}
