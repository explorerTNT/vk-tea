package com.vktea.feed;

import android.content.Context;
import android.content.SharedPreferences;
import android.text.TextUtils;

import java.util.Iterator;
import java.util.LinkedHashSet;

/**
 * Записи, которые уже показывались в ленте. Популярный блок ставит их ниже свежих,
 * чтобы верх ленты не стоял на месте несколько дней.
 *
 * <p>Хранит не больше {@link #LIMIT} идентификаторов, старые вытесняются. Список общий
 * для всех экранов приложения и отдельный для каждой учётной записи.</p>
 */
final class FeedSeen implements FeedRanker.Seen {
    private static final String PREFS = "feed_seen";
    private static final int LIMIT = 600;

    private final SharedPreferences prefs;
    private final String key;
    private final LinkedHashSet<String> seen = new LinkedHashSet<>();

    FeedSeen(Context context, String account) {
        this(context.getApplicationContext().getSharedPreferences(PREFS, Context.MODE_PRIVATE), "seen_" + account);
    }

    FeedSeen(SharedPreferences prefs, String key) {
        this.prefs = prefs;
        this.key = key;
        String stored = prefs.getString(key, "");
        if (!stored.isEmpty()) {
            for (String id : stored.split("\n")) if (!id.isEmpty()) seen.add(id);
        }
    }

    boolean contains(String id) {
        return id != null && seen.contains(id);
    }

    @Override public boolean seen(String id) {
        return contains(id);
    }

    int size() {
        return seen.size();
    }

    /** Помечает запись показанной и сохраняет список. */
    @Override public void mark(String id) {
        if (id == null) return;
        seen.remove(id);
        if (seen.size() >= LIMIT) {
            Iterator<String> oldest = seen.iterator();
            oldest.next();
            oldest.remove();
        }
        seen.add(id);
        prefs.edit().putString(key, TextUtils.join("\n", seen)).apply();
    }

    /** Идентификатор записи в ленте или {@code null}, если определить его нельзя. */
    static String id(Post post) {
        if (post == null || post.likeItemId == 0) return null;
        return post.likeOwnerId + "_" + post.likeItemId;
    }
}
