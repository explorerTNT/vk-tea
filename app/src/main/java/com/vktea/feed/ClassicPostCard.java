package com.vktea.feed;

import android.content.Context;
import android.content.res.ColorStateList;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.FrameLayout;
import android.widget.TextView;

import androidx.core.content.ContextCompat;
import androidx.recyclerview.widget.RecyclerView;

import com.vktea.R;
import com.vktea.ui.AppearanceSettings;
import com.vktea.ui.TeaColors;

/**
 * Внешний вид записи в классической теме, как в Coffee: белая карточка со скруглением 2dp
 * на сером фоне, текст с полями 4/6dp, заголовок репоста под его содержимым,
 * счётчики 15dp обычным начертанием.
 */
final class ClassicPostCard {
    private ClassicPostCard() { }

    static boolean classic(Context context) {
        return !AppearanceSettings.isStyleB(context);
    }

    /** Список записей получает серую подложку и отступ перед первой карточкой. */
    static void prepareList(RecyclerView list) {
        Context context = list.getContext();
        if (!classic(context)) return;
        float density = context.getResources().getDisplayMetrics().density;
        list.setBackgroundResource(R.color.card_substrate);
        list.setPadding(list.getPaddingLeft(), Math.round(8 * density), list.getPaddingRight(), list.getPaddingBottom());
    }

    /** Плашка новых записей в Coffee - синяя пилюля поверх списка, а не полоса на всю ширину. */
    static void newPostsPill(TextView pill) {
        Context context = pill.getContext();
        if (!classic(context)) return;
        float density = context.getResources().getDisplayMetrics().density;
        FrameLayout.LayoutParams params = new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, Math.round(36 * density));
        params.gravity = Gravity.TOP | Gravity.CENTER_HORIZONTAL;
        params.topMargin = Math.round(8 * density);
        pill.setLayoutParams(params);
        pill.setBackgroundResource(R.drawable.bg_new_posts_pill);
        pill.setPaddingRelative(Math.round(20 * density), 0, Math.round(20 * density), 0);
    }

    static void apply(View item) {
        Context context = item.getContext();
        if (!classic(context)) return;
        float density = context.getResources().getDisplayMetrics().density;
        GradientDrawable card = new GradientDrawable();
        card.setColor(TeaColors.get(context, R.color.bg_card));
        card.setCornerRadius(2 * density);
        item.setBackground(card);
        // Зазоры между карточками задаёт нижнее поле: 3dp, как в Coffee.
        ViewGroup.LayoutParams raw = item.getLayoutParams();
        if (raw instanceof ViewGroup.MarginLayoutParams) {
            ViewGroup.MarginLayoutParams margins = (ViewGroup.MarginLayoutParams) raw;
            margins.bottomMargin = Math.round(3 * density);
            item.setLayoutParams(raw);
        }

        TextView text = item.findViewById(R.id.post_text);
        if (text != null) {
            text.setPaddingRelative(Math.round(16 * density), Math.round(4 * density),
                    Math.round(16 * density), Math.round(6 * density));
            text.setLineSpacing(4 * density, 1f);
        }

        ViewGroup repost = item.findViewById(R.id.post_repost);
        TextView repostText = item.findViewById(R.id.repost_text);
        if (repost != null && repostText != null) {
            repost.setPaddingRelative(Math.round(16 * density), repost.getPaddingTop(),
                    Math.round(16 * density), repost.getPaddingBottom());
            // В Coffee автор репоста подписан под текстом и вложениями, а не над ними.
            if (repost.getChildCount() == 3 && repost.getChildAt(1) == repostText) {
                View header = repost.getChildAt(0);
                repost.removeView(header);
                repost.addView(header);
                header.setPaddingRelative(0, Math.round(2 * density), 0, Math.round(2 * density));
            }
        }

        for (int id : new int[]{R.id.post_likes, R.id.post_comments, R.id.post_reposts, R.id.post_views}) {
            TextView counter = item.findViewById(id);
            if (counter == null) continue;
            counter.setTypeface(Typeface.DEFAULT);
            counter.setTextSize(TypedValue.COMPLEX_UNIT_SP, 15);
            counter.setCompoundDrawablePadding(Math.round(10 * density));
            counter.setCompoundDrawableTintList(ColorStateList.valueOf(
                    ContextCompat.getColor(context, R.color.post_counter_icon)));
        }
    }
}
