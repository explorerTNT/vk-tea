package com.vktea.msg;

import android.content.Context;
import android.widget.ImageView;

import com.bumptech.glide.Glide;
import com.vktea.R;

import org.json.JSONObject;

/** Consistent avatar replacement for recycled dialog rows, message bubbles and chat headers. */
public final class MessageAvatars {
    interface Images {
        void clear(ImageView target);
        void load(ImageView target, String url, int placeholder);
        /** Знает владельца аватара: кэш ищет по нему, поэтому переклейка строки не скачивает заново. */
        default void load(ImageView target, long id, String url, int placeholder) {
            load(target, url, placeholder);
        }
    }
    private static final Images GLIDE = new Images() {
        @Override public void clear(ImageView target) {
            Glide.with(target.getContext().getApplicationContext()).clear(target);
            target.setImageDrawable(null);
        }
        @Override public void load(ImageView target, String url, int placeholder) {
            load(target, 0, url, placeholder);
        }
        @Override public void load(ImageView target, long id, String url, int placeholder) {
            AvatarStore.get(target.getContext()).bind(target, id, url, placeholder);
        }
    };
    private MessageAvatars() { }

    public static void bind(ImageView target, String url, boolean group) {
        bind(target, 0, url, group);
    }

    /** С идентификатором владельца аватар переживает прокрутку и перезагрузку списка из кэша. */
    public static void bind(ImageView target, long id, String url, boolean group) {
        bind(target, id, url, group, GLIDE);
    }

    /** «Избранное» (the chat with yourself) is drawn as the bookmark glyph, never as the account photo. */
    public static void bindFavorites(ImageView target) { favorites(target, GLIDE); }

    /** Dialog rows: «Избранное» shows the bookmark glyph, every other peer shows its photo. */
    public static void bindDialog(ImageView target, long peerId, String url, boolean group) {
        bindDialog(target, peerId, url, group, GLIDE);
    }

    static void bindDialog(ImageView target, long peerId, String url, boolean group, Images images) {
        if (DialogsParser.isSelfChat(target.getContext(), peerId)) {
            favorites(target, images);
            return;
        }
        target.setPadding(0, 0, 0, 0);
        target.setScaleType(ImageView.ScaleType.CENTER_CROP);
        bind(target, peerId, url, group, images);
    }

    private static void favorites(ImageView target, Images images) {
        images.clear(target);
        int pad = Math.round(7 * target.getResources().getDisplayMetrics().density);
        target.setPadding(pad, pad, pad, pad);
        target.setScaleType(ImageView.ScaleType.FIT_CENTER);
        target.setImageResource(R.drawable.ic_favorites);
    }

    static void bind(ImageView target, String url, boolean group, Images images) {
        bind(target, 0, url, group, images);
    }

    static void bind(ImageView target, long id, String url, boolean group, Images images) {
        images.clear(target);
        int placeholder = group ? R.drawable.message_avatar_group : R.drawable.chat_avatar_placeholder;
        target.setImageResource(placeholder);
        if (url != null && !url.trim().isEmpty()) images.load(target, id, url.trim(), placeholder);
    }

    public static void clear(ImageView target) { clear(target, GLIDE); }

    static void clear(ImageView target, Images images) {
        images.clear(target);
        target.setImageResource(R.drawable.chat_avatar_placeholder);
    }

    /** «Очистить кэш» в настройках удаляет и сохранённые аватары. */
    public static void clearCache(Context context) { AvatarStore.get(context).clearAll(); }

    /** VK responses can omit a size or contain an empty/null field rather than a usable URL. */
    public static String photoUrl(JSONObject object) {
        if (object == null) return "";
        String direct = directPhotoUrl(object);
        return direct.isEmpty() ? directPhotoUrl(object.optJSONObject("photo")) : direct;
    }

    private static String directPhotoUrl(JSONObject object) {
        if (object == null) return "";
        for (String key : new String[]{"photo_200", "photo_100", "photo_50"}) {
            Object value = object.opt(key);
            if (value instanceof String && !((String) value).trim().isEmpty()) return ((String) value).trim();
        }
        return "";
    }
}
