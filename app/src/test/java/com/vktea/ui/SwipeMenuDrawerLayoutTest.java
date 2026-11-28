package com.vktea.ui;

import static org.junit.Assert.*;

import android.app.Activity;
import android.os.SystemClock;
import android.view.InputDevice;
import android.view.MotionEvent;
import android.view.View;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.HorizontalScrollView;
import android.widget.ImageView;
import android.widget.SeekBar;

import androidx.core.view.GravityCompat;
import androidx.drawerlayout.widget.DrawerLayout;
import androidx.recyclerview.widget.LinearLayoutManager;
import androidx.recyclerview.widget.RecyclerView;
import androidx.viewpager2.widget.ViewPager2;

import com.vktea.R;
import com.vktea.feed.PostPhotoView;

import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.Robolectric;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.android.controller.ActivityController;
import org.robolectric.annotation.Config;
import org.robolectric.annotation.LooperMode;

/** Exercises real ViewGroup dispatch, not just the gesture classifier. */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 28, qualifiers = "w400dp-h800dp-mdpi")
@LooperMode(LooperMode.Mode.PAUSED)
public class SwipeMenuDrawerLayoutTest {
    private ActivityController<Activity> host;
    private TestDrawer drawer;
    private FrameLayout content;
    private long down;
    private int cancels, ups;

    @Before public void setup() {
        host = Robolectric.buildActivity(Activity.class).setup().visible();
        drawer = new TestDrawer(host.get());
        content = new FrameLayout(host.get());
        drawer.addView(content, new DrawerLayout.LayoutParams(-1, -1));
        View panel = new View(host.get());
        DrawerLayout.LayoutParams params = new DrawerLayout.LayoutParams(300, -1);
        params.gravity = GravityCompat.START;
        drawer.addView(panel, params);
        host.get().setContentView(drawer);
        down = SystemClock.uptimeMillis();
    }

    @After public void cleanup() { host.close(); }

    @Test public void rootLayoutUsesSwipeAwareDrawer() {
        host.get().setTheme(R.style.Theme_VKTea);
        View root = host.get().getLayoutInflater().inflate(R.layout.activity_main, null);
        assertTrue(root instanceof SwipeMenuDrawerLayout);
        assertEquals(host.get().getString(R.string.menu_open),
                root.findViewById(R.id.toolbar_burger).getContentDescription());
    }

    @Test public void swipeDoesNotGenerateClickButExplicitClickIsDelegated() {
        setContent(touchView());
        int[] clicks = {0};
        drawer.setOnClickListener(v -> clicks[0]++);
        sequence(100, 300, 220, 305, MotionEvent.ACTION_UP);
        assertEquals(1, drawer.opens);
        assertEquals(0, clicks[0]);
        assertTrue(drawer.performClick());
        assertEquals(1, clicks[0]);
    }

    @Test public void opensOnDeliberateRightSwipeAndCancelsChildOnlyWhenRecognized() {
        setContent(touchView());
        send(MotionEvent.ACTION_DOWN, 100, 300, 0);
        send(MotionEvent.ACTION_MOVE, 125, 302, 100);
        assertEquals(0, cancels);
        send(MotionEvent.ACTION_MOVE, 180, 305, 200);
        assertEquals(1, cancels);
        assertEquals(0, drawer.opens);
        send(MotionEvent.ACTION_UP, 210, 305, 300);
        assertEquals(1, drawer.opens);
        assertEquals(0, ups);
    }

    @Test public void tapShortVerticalDiagonalLeftAndCancelledGesturesDoNotOpen() {
        setContent(touchView());
        sequence(100, 300, 125, 301, MotionEvent.ACTION_UP);
        sequence(100, 300, 105, 450, MotionEvent.ACTION_UP);
        sequence(100, 300, 200, 390, MotionEvent.ACTION_UP);
        sequence(200, 300, 90, 302, MotionEvent.ACTION_UP);
        sequence(100, 300, 200, 302, MotionEvent.ACTION_CANCEL);
        assertEquals(0, drawer.opens);
        assertEquals(4, ups);
    }

    @Test public void returningBeforeReleaseCancelsOpen() {
        setContent(touchView());
        send(MotionEvent.ACTION_DOWN, 100, 300, 0);
        send(MotionEvent.ACTION_MOVE, 200, 302, 100);
        send(MotionEvent.ACTION_UP, 110, 301, 200);
        assertEquals(0, drawer.opens);
    }

    @Test public void systemEdgesDoNotStealBackGestures() {
        setContent(touchView());
        sequence(2, 300, 150, 302, MotionEvent.ACTION_UP);
        sequence(390, 300, 399, 302, MotionEvent.ACTION_UP);
        assertEquals(0, drawer.opens);
        assertEquals(0, cancels);
    }

    @Test public void nestedPhotoAndImageSurfacesKeepTheirGesturesEvenAtEdge() {
        for (View image : new View[]{new PostPhotoView(host.get()), new ImageView(host.get())}) {
            FrameLayout wrapper = new FrameLayout(host.get());
            image.setOnTouchListener((v, e) -> { if (e.getActionMasked() == MotionEvent.ACTION_CANCEL) cancels++; return true; });
            wrapper.addView(image, new FrameLayout.LayoutParams(-1, -1));
            setContent(wrapper);
            sequence(100, 300, 220, 305, MotionEvent.ACTION_UP);
            sequence(2, 300, 150, 305, MotionEvent.ACTION_UP);
        }
        assertEquals(0, drawer.opens);
        assertEquals(0, cancels);
    }

    @Test public void horizontallyInteractiveContainersAndControlsAreExcludedAtBoundaries() {
        RecyclerView horizontal = new RecyclerView(host.get());
        horizontal.setLayoutManager(new LinearLayoutManager(host.get(), RecyclerView.HORIZONTAL, false));
        for (View surface : new View[]{new SeekBar(host.get()), new EditText(host.get()),
                new HorizontalScrollView(host.get()), horizontal, new ViewPager2(host.get())}) {
            setContent(surface);
            send(MotionEvent.ACTION_DOWN, 100, 300, 0);
            send(MotionEvent.ACTION_MOVE, 220, 305, 100);
            send(MotionEvent.ACTION_UP, 220, 305, 200);
        }
        assertEquals(0, drawer.opens);
    }

    @Test public void childDisallowInterceptIsRespected() {
        View child = touchView();
        child.setOnTouchListener((v, e) -> {
            if (e.getActionMasked() == MotionEvent.ACTION_DOWN) v.getParent().requestDisallowInterceptTouchEvent(true);
            if (e.getActionMasked() == MotionEvent.ACTION_CANCEL) cancels++;
            if (e.getActionMasked() == MotionEvent.ACTION_UP) ups++;
            return true;
        });
        setContent(child);
        sequence(100, 300, 220, 305, MotionEvent.ACTION_UP);
        assertEquals(0, drawer.opens);
        assertEquals(0, cancels);
        assertEquals(1, ups);
    }

    @Test public void multiTouchAndSecondaryButtonNeverOpenDrawer() {
        setContent(touchView());
        send(MotionEvent.ACTION_DOWN, 100, 300, 0);
        pointerDown(50);
        send(MotionEvent.ACTION_MOVE, 220, 300, 100);
        send(MotionEvent.ACTION_UP, 220, 300, 200);
        mouse(MotionEvent.ACTION_DOWN, 100, 300, MotionEvent.BUTTON_SECONDARY, 0);
        mouse(MotionEvent.ACTION_MOVE, 220, 300, MotionEvent.BUTTON_SECONDARY, 100);
        mouse(MotionEvent.ACTION_UP, 220, 300, 0, 200);
        assertEquals(0, drawer.opens);
    }

    @Test public void multiTouchAfterRecognitionCancelsOpen() {
        setContent(touchView());
        send(MotionEvent.ACTION_DOWN, 100, 300, 0);
        send(MotionEvent.ACTION_MOVE, 200, 300, 100);
        pointerDown(150);
        send(MotionEvent.ACTION_UP, 220, 300, 200);
        assertEquals(0, drawer.opens);
    }

    private View touchView() {
        View view = new View(host.get());
        view.setOnTouchListener((v, e) -> {
            if (e.getActionMasked() == MotionEvent.ACTION_CANCEL) cancels++;
            if (e.getActionMasked() == MotionEvent.ACTION_UP) ups++;
            return true;
        });
        return view;
    }

    private void setContent(View view) {
        content.removeAllViews();
        content.addView(view, new FrameLayout.LayoutParams(-1, -1));
        drawer.measure(View.MeasureSpec.makeMeasureSpec(400, View.MeasureSpec.EXACTLY),
                View.MeasureSpec.makeMeasureSpec(800, View.MeasureSpec.EXACTLY));
        drawer.layout(0, 0, 400, 800);
    }

    private void sequence(float x1, float y1, float x2, float y2, int end) {
        down += 1_000;
        send(MotionEvent.ACTION_DOWN, x1, y1, 0);
        send(MotionEvent.ACTION_MOVE, x2, y2, 100);
        send(end, x2, y2, 200);
    }
    private void send(int action, float x, float y, long elapsed) {
        MotionEvent event = MotionEvent.obtain(down, down + elapsed, action, x, y, 0);
        drawer.dispatchTouchEvent(event);
        event.recycle();
    }
    private void pointerDown(long elapsed) {
        MotionEvent.PointerProperties[] p = new MotionEvent.PointerProperties[2];
        MotionEvent.PointerCoords[] c = new MotionEvent.PointerCoords[2];
        for (int i = 0; i < 2; i++) {
            p[i] = new MotionEvent.PointerProperties(); p[i].id = i; p[i].toolType = MotionEvent.TOOL_TYPE_FINGER;
            c[i] = new MotionEvent.PointerCoords(); c[i].x = 150 + 40 * i; c[i].y = 300; c[i].pressure = c[i].size = 1;
        }
        MotionEvent event = MotionEvent.obtain(down, down + elapsed, MotionEvent.ACTION_POINTER_DOWN | (1 << 8),
                2, p, c, 0, 0, 1, 1, 0, 0, InputDevice.SOURCE_TOUCHSCREEN, 0);
        drawer.dispatchTouchEvent(event); event.recycle();
    }
    private void mouse(int action, float x, float y, int buttons, long elapsed) {
        MotionEvent.PointerProperties[] p = {new MotionEvent.PointerProperties()};
        p[0].id = 0; p[0].toolType = MotionEvent.TOOL_TYPE_MOUSE;
        MotionEvent.PointerCoords[] c = {new MotionEvent.PointerCoords()};
        c[0].x = x; c[0].y = y; c[0].pressure = c[0].size = 1;
        MotionEvent event = MotionEvent.obtain(down, down + elapsed, action, 1, p, c, 0, buttons,
                1, 1, 0, 0, InputDevice.SOURCE_MOUSE, 0);
        drawer.dispatchTouchEvent(event); event.recycle();
    }

    private static final class TestDrawer extends SwipeMenuDrawerLayout {
        int opens;
        TestDrawer(Activity activity) { super(activity); }
        @Override public void openDrawer(int gravity) { assertEquals(GravityCompat.START, gravity); opens++; }
    }
}
