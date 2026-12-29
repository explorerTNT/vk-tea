package com.vktea.ui;

import android.content.Context;
import android.content.res.Configuration;
import android.graphics.Typeface;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;

import androidx.annotation.NonNull;
import androidx.core.content.ContextCompat;

import com.vktea.R;

/**
 * Классическая тема: строки списков с размерами и цветами Coffee. Современная тема
 * раскрашивает те же разметки сама, поэтому всё здесь применяется только к классике.
 */
public final class ClassicRows {
    private ClassicRows() { }

    public static boolean classic(Context context) { return !AppearanceSettings.isStyleB(context); }

    public static int dp(Context context, int dp) {
        return Math.round(dp * context.getResources().getDisplayMetrics().density);
    }

    private static boolean night(Context context) {
        return (context.getResources().getConfiguration().uiMode & Configuration.UI_MODE_NIGHT_MASK)
                == Configuration.UI_MODE_NIGHT_YES;
    }

    private static void sp(TextView view, int sp) {
        view.setTextSize(TypedValue.COMPLEX_UNIT_SP, sp);
    }

    /**
     * Строка диалога как в Coffee (DialogEntryView): высота 84, снимок 64 у левого края,
     * заголовок 17 обычным начертанием, выжимка 15 в две строки, линия снизу от 88.
     */
    public static void dialogRow(View item) {
        Context context = item.getContext();
        LinearLayout root = (LinearLayout) item;
        root.setMinimumHeight(dp(context, 84));
        root.setPadding(0, 0, dp(context, 16), 0);
        ImageView avatar = root.findViewById(R.id.dialog_avatar);
        ViewGroup.MarginLayoutParams photo = (ViewGroup.MarginLayoutParams) avatar.getLayoutParams();
        photo.width = photo.height = dp(context, 64);
        photo.setMarginStart(dp(context, 12));
        photo.setMarginEnd(dp(context, 12));
        photo.topMargin = dp(context, 10);
        photo.bottomMargin = dp(context, 10);
        avatar.setLayoutParams(photo);
        TextView name = root.findViewById(R.id.dialog_name);
        sp(name, 17);
        name.setTypeface(Typeface.DEFAULT);
        TextView excerpt = root.findViewById(R.id.dialog_excerpt);
        sp(excerpt, 15);
        excerpt.setSingleLine(false);
        excerpt.setMaxLines(2);
        sp(root.findViewById(R.id.dialog_time), 12);
        TextView unread = root.findViewById(R.id.dialog_unread);
        sp(unread, 14);
        unread.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        unread.setBackgroundResource(R.drawable.bg_unread_classic);
        unread.setPadding(dp(context, 8), dp(context, 4), dp(context, 8), dp(context, 4));
        unread.setTextColor(0xFFFFFFFF);
        item.setForeground(ContextCompat.getDrawable(context, R.drawable.classic_dialog_divider));
        if (!night(context)) {
            excerpt.setTextColor(0xFF78797A);
            ((TextView) root.findViewById(R.id.dialog_time)).setTextColor(0xFF78797A);
        }
    }

    /** Счётчик непрочитанного в Coffee не укорачивается. */
    public static String unreadCount(int count) { return String.valueOf(count); }

    /** Дата в чате: по центру, 13, полужирная, высота 32. */
    public static void date(TextView date) {
        Context context = date.getContext();
        sp(date, 13);
        date.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        date.setMinHeight(dp(context, 32));
        date.setGravity(Gravity.CENTER);
        date.setPaddingRelative(dp(context, 7), 0, dp(context, 55), 0);
        if (!night(context)) date.setTextColor(0xFF78838F);
    }

    /** Строка друга как в Coffee (user_item): только имя в одну строку, без статуса и линии. */
    public static void friendRow(View item) {
        Context context = item.getContext();
        ViewGroup root = (ViewGroup) item;
        root.getChildAt(root.getChildCount() - 1).setVisibility(View.GONE);
        LinearLayout row = (LinearLayout) root.getChildAt(0);
        row.setMinimumHeight(0);
        row.setPaddingRelative(dp(context, 16), dp(context, 8), dp(context, 16), dp(context, 8));
        TextView name = item.findViewById(R.id.friend_name);
        name.setSingleLine(true);
        name.setMaxLines(1);
    }

    /** Строка сообщества как в Coffee (group_item): имя в одну строку и одна строка описания. */
    public static void groupRow(View item) {
        Context context = item.getContext();
        ViewGroup root = (ViewGroup) item;
        root.getChildAt(root.getChildCount() - 1).setVisibility(View.GONE);
        LinearLayout row = (LinearLayout) root.getChildAt(0);
        row.setMinimumHeight(0);
        row.setPaddingRelative(dp(context, 16), dp(context, 10), dp(context, 16), dp(context, 10));
        TextView name = item.findViewById(R.id.group_name);
        name.setSingleLine(true);
        name.setMaxLines(1);
        TextView subtitle = item.findViewById(R.id.group_subtitle);
        LinearLayout.LayoutParams params = (LinearLayout.LayoutParams) subtitle.getLayoutParams();
        params.topMargin = dp(context, 2);
        subtitle.setLayoutParams(params);
        if (!night(context)) subtitle.setTextColor(0x8A000000);
    }

    /** Снимок собеседника в шапке чата Coffee чуть больше нашего. */
    public static void toolbarLogo(@NonNull ImageView logo) {
        Context context = logo.getContext();
        ViewGroup.LayoutParams params = logo.getLayoutParams();
        params.width = dp(context, 40);
        params.height = dp(context, 40);
        logo.setLayoutParams(params);
    }

    /**
     * Аватар в строке сообщения стоит у первого сообщения группы, сверху, как в Coffee.
     * Остальные строки группы оставляют под него место, а в личной переписке его нет совсем.
     */
    public static void senderAvatar(@NonNull ImageView avatar, boolean groupChat, boolean show) {
        ViewGroup.MarginLayoutParams params = (ViewGroup.MarginLayoutParams) avatar.getLayoutParams();
        if (params instanceof LinearLayout.LayoutParams) {
            ((LinearLayout.LayoutParams) params).gravity = Gravity.TOP;
            avatar.setLayoutParams(params);
        }
        avatar.setVisibility(!groupChat ? View.GONE : show ? View.VISIBLE : View.INVISIBLE);
    }
}
