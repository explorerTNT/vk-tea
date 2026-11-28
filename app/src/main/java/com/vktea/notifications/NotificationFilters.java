package com.vktea.notifications;

import android.content.Context;
import com.vktea.auth.Session;
import java.util.LinkedHashSet;
import java.util.Set;

/** Validated filter values and account-local preferences. Empty means VK defaults. */
final class NotificationFilters {
    static final String[] KEYS = {"wall", "mentions", "comments", "likes", "reposts", "followers", "friends", "market"};
    private static final String PREFS = "notification_filters";

    private NotificationFilters() { }

    static String canonical(String value) {
        if (value == null || value.isEmpty()) return "";
        Set<String> requested = new LinkedHashSet<>();
        for (String item : value.split(",", -1)) {
            boolean known = false;
            for (String key : KEYS) if (key.equals(item)) { known = true; break; }
            if (!known || !requested.add(item)) throw new IllegalArgumentException("Invalid notification filter");
        }
        StringBuilder result = new StringBuilder();
        for (String key : KEYS) if (requested.contains(key)) {
            if (result.length() != 0) result.append(',');
            result.append(key);
        }
        return result.toString();
    }

    static String read(Context context) {
        String key = accountKey(context);
        if (key == null) return "";
        String value = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getString(key, "");
        try { return canonical(value); } catch (IllegalArgumentException ignored) { return ""; }
    }

    static void write(Context context, String value) {
        String key = accountKey(context);
        if (key == null) return;
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putString(key, canonical(value)).apply();
    }

    private static String accountKey(Context context) {
        Session.Snapshot session = Session.snapshot(context);
        return session.token != null && !session.token.isEmpty() && session.userId != null
                && session.userId.matches("[1-9][0-9]{0,18}") ? session.userId : null;
    }
}
