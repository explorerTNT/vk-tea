package com.vktea.ui;

import android.content.Context;
import android.content.res.ColorStateList;
import android.graphics.Typeface;
import android.text.TextUtils;
import android.view.Gravity;
import android.view.View;
import android.widget.ImageView;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.TextView;

import androidx.core.widget.ImageViewCompat;

import com.vktea.R;

import java.util.function.IntConsumer;

/** Bottom shortcuts for the optional B layout; all destinations are existing sections. */
public final class StyleBBottomBar extends LinearLayout {
    private final ImageView[] icons = new ImageView[5];
    private final TextView[] labels = new TextView[5];
    private final View[] buttons = new View[5];
    private final int[] ids = {R.id.style_b_nav_feed, R.id.style_b_nav_media,
            R.id.style_b_nav_messages, R.id.style_b_nav_groups, R.id.style_b_nav_profile};
    private final int[] images = {R.drawable.style_b_nav_home, R.drawable.style_b_nav_video,
            R.drawable.style_b_nav_messages, R.drawable.style_b_nav_groups, R.drawable.style_b_nav_profile};
    private final int[] texts = {R.string.style_b_nav_feed, R.string.style_b_nav_video,
            R.string.style_b_nav_messages, R.string.style_b_nav_groups, R.string.style_b_nav_profile};
    private boolean music;
    private TextView unreadBadge;

    /** Allows tooling to preview the view without installing application navigation. */
    public StyleBBottomBar(Context context) {
        this(context, ignored -> { });
    }

    public StyleBBottomBar(Context context, IntConsumer onSelection) {
        super(context);
        setId(R.id.style_b_bottom_bar);
        setOrientation(HORIZONTAL);
        setGravity(Gravity.CENTER);
        setBackgroundColor(TeaColors.get(context, R.color.brand_bar));
        float density = getResources().getDisplayMetrics().density;
        for (int i = 0; i < buttons.length; i++) {
            final int index = i;
            LinearLayout button = new LinearLayout(context);
            button.setId(ids[i]);
            button.setOrientation(VERTICAL);
            button.setGravity(Gravity.CENTER);
            button.setMinimumHeight(Math.round(60 * density));
            button.setPadding(0, Math.round(5 * density), 0, Math.round(5 * density));
            button.setClickable(true);
            button.setFocusable(true);
            button.setContentDescription(context.getString(texts[i]));
            android.util.TypedValue selectable = new android.util.TypedValue();
            if (context.getTheme().resolveAttribute(android.R.attr.selectableItemBackground, selectable, true)) {
                button.setBackgroundResource(selectable.resourceId);
            }
            ImageView icon = new ImageView(context);
            icon.setImageResource(images[i]);
            icon.setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_NO);
            if (i == 2) {
                FrameLayout iconBox = new FrameLayout(context);
                FrameLayout.LayoutParams iconPosition = new FrameLayout.LayoutParams(
                        Math.round(24 * density), Math.round(24 * density), Gravity.CENTER);
                iconBox.addView(icon, iconPosition);
                unreadBadge = new TextView(context);
                unreadBadge.setBackgroundResource(R.drawable.bg_unread);
                int badgeColor = TeaColors.get(context, R.color.vk_blue);
                unreadBadge.setTextColor(androidx.core.graphics.ColorUtils.calculateContrast(android.graphics.Color.BLACK, badgeColor)
                        >= androidx.core.graphics.ColorUtils.calculateContrast(android.graphics.Color.WHITE, badgeColor)
                        ? android.graphics.Color.BLACK : android.graphics.Color.WHITE);
                unreadBadge.setTextSize(9);
                unreadBadge.setGravity(Gravity.CENTER);
                unreadBadge.setMinWidth(Math.round(16 * density));
                unreadBadge.setMinHeight(Math.round(16 * density));
                unreadBadge.setPadding(Math.round(3 * density), 0, Math.round(3 * density), 0);
                unreadBadge.setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_NO);
                unreadBadge.setVisibility(GONE);
                iconBox.addView(unreadBadge, new FrameLayout.LayoutParams(
                        LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT, Gravity.TOP | Gravity.END));
                button.addView(iconBox, new LayoutParams(Math.round(40 * density), Math.round(28 * density)));
            } else {
                button.addView(icon, new LayoutParams(Math.round(24 * density), Math.round(28 * density)));
            }
            TextView label = new TextView(context);
            label.setText(texts[i]);
            label.setTextSize(10);
            label.setGravity(Gravity.CENTER);
            label.setSingleLine(true);
            label.setEllipsize(TextUtils.TruncateAt.END);
            label.setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_NO);
            button.addView(label, new LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT));
            button.setOnClickListener(v -> onSelection.accept(index == 1 && music ? R.id.menu_audios : ids[index]));
            addView(button, new LayoutParams(0, LayoutParams.WRAP_CONTENT, 1));
            buttons[i] = button;
            icons[i] = icon;
            labels[i] = label;
        }
        setSelectedSection(0);
    }

    public void setUnreadCount(int count) {
        int unread = Math.max(0, count);
        unreadBadge.setVisibility(unread == 0 ? GONE : VISIBLE);
        unreadBadge.setText(unread > 99 ? "99+" : String.valueOf(unread));
        buttons[2].setContentDescription(unread == 0 ? getContext().getString(R.string.style_b_nav_messages)
                : getContext().getString(R.string.style_b_nav_unread, unread));
    }

    public void setSelectedSection(int section) {
        music = section == R.id.menu_audios;
        icons[1].setImageResource(music ? R.drawable.style_b_nav_music : R.drawable.style_b_nav_video);
        labels[1].setText(music ? R.string.style_b_nav_music : R.string.style_b_nav_video);
        buttons[1].setContentDescription(getContext().getString(music ? R.string.style_b_nav_music : R.string.style_b_nav_video));
        int selected = section == R.id.menu_news ? 0
                : section == R.id.menu_videos || music ? 1
                : section == R.id.menu_messages ? 2
                : section == R.id.menu_groups ? 3
                : section == R.id.style_b_nav_profile ? 4 : -1;
        int active = TeaColors.get(getContext(), R.color.vk_blue);
        int inactive = TeaColors.get(getContext(), R.color.post_icons);
        for (int i = 0; i < buttons.length; i++) {
            boolean isSelected = i == selected;
            buttons[i].setSelected(isSelected);
            ImageViewCompat.setImageTintList(icons[i], ColorStateList.valueOf(isSelected ? active : inactive));
            labels[i].setTextColor(isSelected ? active : inactive);
            labels[i].setTypeface(null, isSelected ? Typeface.BOLD : Typeface.NORMAL);
        }
    }
}
