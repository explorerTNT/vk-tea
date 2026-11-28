package com.vktea.ui;

import android.content.Context;
import android.util.AttributeSet;
import android.view.MotionEvent;
import android.view.SurfaceView;
import android.view.TextureView;
import android.view.View;
import android.view.ViewConfiguration;
import android.view.ViewGroup;
import android.webkit.WebView;
import android.widget.EditText;
import android.widget.HorizontalScrollView;
import android.widget.ImageView;
import android.widget.SeekBar;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.core.graphics.Insets;
import androidx.core.view.GravityCompat;
import androidx.core.view.ViewCompat;
import androidx.core.view.WindowInsetsCompat;
import androidx.drawerlayout.widget.DrawerLayout;
import androidx.recyclerview.widget.RecyclerView;
import androidx.viewpager2.widget.ViewPager2;

/** Opens the main menu from a deliberate horizontal swipe outside media and interactive surfaces. */
public class SwipeMenuDrawerLayout extends DrawerLayout {
    private final float threshold;
    private final float slop;
    private boolean candidate;
    private boolean intercepted;
    private boolean invalid;
    private float startX, startY;

    public SwipeMenuDrawerLayout(@NonNull Context context) { this(context, null); }

    public SwipeMenuDrawerLayout(@NonNull Context context, @Nullable AttributeSet attrs) {
        this(context, attrs, 0);
    }

    public SwipeMenuDrawerLayout(@NonNull Context context, @Nullable AttributeSet attrs, int style) {
        super(context, attrs, style);
        slop = ViewConfiguration.get(context).getScaledTouchSlop();
        threshold = Math.max(slop * 2f, 48f * getResources().getDisplayMetrics().density);
    }

    @Override public boolean onInterceptTouchEvent(MotionEvent event) {
        if (isDrawerOpen(GravityCompat.START) || isDrawerVisible(GravityCompat.START)) {
            candidate = false;
            return super.onInterceptTouchEvent(event);
        }
        switch (event.getActionMasked()) {
            case MotionEvent.ACTION_DOWN:
                intercepted = invalid = false;
                startX = event.getX(); startY = event.getY();
                candidate = event.getPointerCount() == 1 && (event.getButtonState() & MotionEvent.BUTTON_SECONDARY) == 0
                        && getDrawerLockMode(GravityCompat.START) != LOCK_MODE_LOCKED_CLOSED
                        && outsideSystemEdges(startX) && !protectedAt(startX, startY);
                return false;
            case MotionEvent.ACTION_POINTER_DOWN:
                candidate = false;
                return false;
            case MotionEvent.ACTION_MOVE:
                if (!candidate || event.getPointerCount() != 1) return false;
                if ((event.getButtonState() & MotionEvent.BUTTON_SECONDARY) != 0) {
                    candidate = false;
                    return false;
                }
                float dx = event.getX() - startX, dy = event.getY() - startY;
                if (dx < -slop || Math.abs(dy) > slop && Math.abs(dy) >= Math.abs(dx) * .75f) {
                    candidate = false;
                    return false;
                }
                if (dx >= threshold && dx > Math.abs(dy) * 1.5f) {
                    candidate = false;
                    intercepted = true;
                    return true;
                }
                return false;
            case MotionEvent.ACTION_UP:
            case MotionEvent.ACTION_CANCEL:
                candidate = false;
                return false;
            default:
                return false;
        }
    }

    // This handler recognizes swipes only; clicks stay with children or DrawerLayout.
    // The toolbar button supplies the accessible action, so no click is synthesized here.
    @android.annotation.SuppressLint("ClickableViewAccessibility")
    @Override public boolean onTouchEvent(MotionEvent event) {
        if (!intercepted) return super.onTouchEvent(event);
        if ((event.getButtonState() & MotionEvent.BUTTON_SECONDARY) != 0) invalid = true;
        switch (event.getActionMasked()) {
            case MotionEvent.ACTION_POINTER_DOWN:
                invalid = true;
                break;
            case MotionEvent.ACTION_CANCEL:
                invalid = true;
                intercepted = false;
                break;
            case MotionEvent.ACTION_UP:
                float dx = event.getX() - startX, dy = event.getY() - startY;
                if (!invalid && event.getPointerCount() == 1 && dx >= threshold && dx > Math.abs(dy) * 1.5f)
                    openDrawer(GravityCompat.START);
                intercepted = false;
                break;
            default:
                break;
        }
        return true;
    }

    @Override public boolean performClick() {
        // A swipe is not a click; retain View's normal click contract for explicit callers.
        return super.performClick();
    }

    private boolean outsideSystemEdges(float x) {
        float fallback = 24f * getResources().getDisplayMetrics().density;
        WindowInsetsCompat insets = ViewCompat.getRootWindowInsets(this);
        Insets gestures = insets == null ? Insets.NONE : insets.getInsets(WindowInsetsCompat.Type.systemGestures());
        return x >= Math.max(fallback, gestures.left) && x < getWidth() - Math.max(fallback, gestures.right);
    }

    private boolean protectedAt(float x, float y) {
        // The first child is the activity content; the other child is the closed drawer.
        View content = getChildCount() == 0 ? null : getChildAt(0);
        return content != null && contains(content, x, y)
                && protectedDescendant(content, x - content.getLeft(), y - content.getTop());
    }

    private static boolean protectedDescendant(View view, float x, float y) {
        if (view instanceof ImageView || view instanceof SeekBar || view instanceof EditText
                || view instanceof HorizontalScrollView || view instanceof ViewPager2 || view instanceof WebView
                || view instanceof SurfaceView || view instanceof TextureView) return true;
        if (view instanceof RecyclerView) {
            RecyclerView.LayoutManager manager = ((RecyclerView) view).getLayoutManager();
            if (manager != null && manager.canScrollHorizontally()) return true;
        }
        if (view.canScrollHorizontally(-1) || view.canScrollHorizontally(1)) return true;
        if (!(view instanceof ViewGroup)) return false;
        ViewGroup group = (ViewGroup) view;
        for (int i = group.getChildCount() - 1; i >= 0; i--) {
            View child = group.getChildAt(i);
            float childX = x + group.getScrollX(), childY = y + group.getScrollY();
            if (child.getVisibility() == VISIBLE && contains(child, childX, childY)
                    && protectedDescendant(child, childX - child.getLeft(), childY - child.getTop())) return true;
        }
        return false;
    }

    private static boolean contains(View child, float x, float y) {
        return x >= child.getLeft() && x < child.getRight() && y >= child.getTop() && y < child.getBottom();
    }
}
