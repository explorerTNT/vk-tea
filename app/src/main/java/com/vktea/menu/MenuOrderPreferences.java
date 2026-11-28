package com.vktea.menu;

import android.content.Context;
import android.content.res.Resources;

import org.json.JSONArray;
import org.json.JSONException;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/** Stores resource entry names, which remain stable when numeric resource IDs change. */
public final class MenuOrderPreferences {
    private static final String PREFS = "menu_order";
    private static final String ORDER = "items";

    private MenuOrderPreferences() { }

    public static List<MenuEntry> load(Context context, List<MenuEntry> defaults) {
        String saved = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getString(ORDER, null);
        return order(context.getResources(), defaults, saved);
    }

    public static void save(Context context, List<MenuEntry> entries) {
        JSONArray saved = new JSONArray();
        for (MenuEntry entry : entries) saved.put(key(context.getResources(), entry));
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
                .putString(ORDER, saved.toString()).apply();
    }

    public static void reset(Context context) {
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().remove(ORDER).apply();
    }

    static List<MenuEntry> order(Resources resources, List<MenuEntry> defaults, String saved) {
        Map<String, MenuEntry> byKey = new LinkedHashMap<>();
        for (MenuEntry entry : defaults) byKey.put(key(resources, entry), entry);
        List<MenuEntry> result = new ArrayList<>();
        Set<String> seen = new HashSet<>();
        if (saved != null) {
            try {
                JSONArray keys = new JSONArray(saved);
                for (int i = 0; i < keys.length(); i++) {
                    String key = keys.optString(i, "");
                    MenuEntry entry = byKey.get(key);
                    if (entry != null && seen.add(key)) result.add(entry);
                }
            } catch (JSONException ignored) {
                // Invalid preferences fall back to the default list.
            }
        }
        for (Map.Entry<String, MenuEntry> entry : byKey.entrySet()) {
            if (seen.add(entry.getKey())) result.add(entry.getValue());
        }
        return result;
    }

    private static String key(Resources resources, MenuEntry entry) {
        return resources.getResourceEntryName(entry.id);
    }
}
