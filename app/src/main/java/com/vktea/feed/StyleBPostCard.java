package com.vktea.feed;

import android.content.res.ColorStateList;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.RippleDrawable;
import android.view.View;
import android.view.ViewGroup;
import android.widget.RelativeLayout;

import com.vktea.R;
import com.vktea.ui.AppearanceSettings;
import com.vktea.ui.TeaColors;

/** Applies the same opt-in surface to cards in news, walls and post details. */
final class StyleBPostCard {
    private StyleBPostCard() { }

    static void apply(View item) {
        if (!AppearanceSettings.isStyleB(item.getContext())) return;
        float density = item.getResources().getDisplayMetrics().density;
        GradientDrawable background = new GradientDrawable();
        background.setColor(TeaColors.get(item.getContext(), R.color.bg_card));
        background.setCornerRadius(18 * density);
        item.setBackground(background);
        item.setClipToOutline(true);
        ViewGroup.LayoutParams raw = item.getLayoutParams();
        if (raw instanceof ViewGroup.MarginLayoutParams) {
            ViewGroup.MarginLayoutParams margins = (ViewGroup.MarginLayoutParams) raw;
            margins.setMarginStart(Math.round(12 * density));
            margins.setMarginEnd(Math.round(12 * density));
            margins.bottomMargin = Math.round(10 * density);
            item.setLayoutParams(margins);
        }
        View divider = item.findViewById(R.id.post_divider);
        if (divider != null) divider.setVisibility(View.GONE);
        for (int id : new int[]{R.id.post_likes, R.id.post_comments, R.id.post_reposts}) {
            View action = item.findViewById(id);
            if (action == null) continue;
            GradientDrawable pill = new GradientDrawable();
            pill.setColor(TeaColors.get(item.getContext(), R.color.surface_secondary));
            pill.setCornerRadius(24 * density);
            action.setBackground(new RippleDrawable(ColorStateList.valueOf(0x33FFFFFF), pill, null));
        }
        View reposts = item.findViewById(R.id.post_reposts);
        if (reposts != null) {
            ViewGroup.LayoutParams rawReposts = reposts.getLayoutParams();
            if (rawReposts instanceof RelativeLayout.LayoutParams) {
                // Classic keeps the transparent stretch between the counters; the pill makes it visible.
                RelativeLayout.LayoutParams rule = (RelativeLayout.LayoutParams) rawReposts;
                rule.removeRule(RelativeLayout.START_OF);
                rule.removeRule(RelativeLayout.LEFT_OF);
                reposts.setLayoutParams(rule);
            }
        }
    }
}
