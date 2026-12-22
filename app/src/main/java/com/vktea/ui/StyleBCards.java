package com.vktea.ui;

import android.graphics.Color;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.GradientDrawable;
import android.view.View;
import android.view.ViewGroup;
import com.google.android.material.tabs.TabLayout;
import com.vktea.R;

/** Presentation helpers for the opt-in B screens. They do not install event handlers. */
public final class StyleBCards {
    private StyleBCards() { }

    public static void card(View view, boolean preserveRipple, int horizontalDp, int bottomDp) {
        Drawable previous = view.getBackground();
        GradientDrawable background = new GradientDrawable();
        background.setColor(TeaColors.get(view.getContext(), R.color.bg_card));
        background.setCornerRadius(dp(view, 18));
        view.setBackground(background);
        if (preserveRipple && previous != null) view.setForeground(previous);
        view.setClipToOutline(true);
        ViewGroup.LayoutParams raw = view.getLayoutParams();
        if (raw instanceof ViewGroup.MarginLayoutParams) {
            ViewGroup.MarginLayoutParams margins = (ViewGroup.MarginLayoutParams) raw;
            margins.setMarginStart(dp(view, horizontalDp));
            margins.setMarginEnd(dp(view, horizontalDp));
            margins.bottomMargin = dp(view, bottomDp);
            view.setLayoutParams(margins);
        }
    }

    public static void tabs(TabLayout tabs) {
        tabs.setBackgroundColor(TeaColors.get(tabs.getContext(), R.color.page_background));
        GradientDrawable indicator = new GradientDrawable();
        indicator.setColor(TeaColors.get(tabs.getContext(), R.color.vk_blue));
        indicator.setCornerRadius(dp(tabs, 24));
        tabs.setSelectedTabIndicator(indicator);
        tabs.setSelectedTabIndicatorColor(TeaColors.get(tabs.getContext(), R.color.vk_blue));
        tabs.setSelectedTabIndicatorGravity(TabLayout.INDICATOR_GRAVITY_STRETCH);
        tabs.setTabIndicatorFullWidth(false);
        tabs.setTabTextColors(TeaColors.get(tabs.getContext(), R.color.section_header), Color.rgb(27, 16, 39));
        tabs.setPaddingRelative(dp(tabs, 8), dp(tabs, 4), dp(tabs, 8), dp(tabs, 4));
    }

    private static int dp(View view, int value) {
        return Math.round(value * view.getResources().getDisplayMetrics().density);
    }
}
