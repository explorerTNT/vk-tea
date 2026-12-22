package com.vktea.search;

import android.content.Context;
import android.net.Uri;

import com.vktea.api.VKApi;
import com.vktea.auth.Session;

import org.json.JSONArray;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;

/** VK directory. Countries are searched locally, since getCountries has no q parameter. */
final class LocationDirectory {
    private static final int PAGE_SIZE = 100;
    private static final int MAX_COUNTRIES = 5000;
    private static final int MAX_COUNTRY_PAGES = 100;
    static final class Place {
        final long id;
        final String title, detail;
        Place(long id, String title, String detail) { this.id = id; this.title = title; this.detail = detail; }
    }
    static final class Page {
        final List<Place> items;
        final int nextOffset;
        final boolean hasMore;
        Page(List<Place> items, int nextOffset, boolean hasMore) {
            this.items = Collections.unmodifiableList(new ArrayList<>(items));
            this.nextOffset = nextOffset;
            this.hasMore = hasMore;
        }
    }
    interface Callback { void success(Page page); void error(); }

    private int generation;
    private long cachedSession = -1;
    private List<Place> cachedCountries;

    void cancel() { generation++; }

    void countries(Context context, String query, int offset, Callback callback) {
        final int request = ++generation;
        final long session = Session.generation();
        if (offset < 0) { callback.error(); return; }
        if (cachedCountries != null && cachedSession == session) {
            deliverCountries(query, offset, cachedCountries, callback);
            return;
        }
        cachedCountries = null;
        cachedSession = -1;
        loadCountries(context.getApplicationContext(), query, offset, 0, 0, request, session,
                new ArrayList<>(), new HashSet<>(), callback);
    }

    private void loadCountries(Context context, String query, int requestedOffset, int offset, int pages,
                               int request, long session, List<Place> all, Set<Long> seen, Callback callback) {
        if (pages >= MAX_COUNTRY_PAGES) { if (current(request, session)) callback.error(); return; }
        VKApi.get(context, "database.getCountries", "need_all=1&count=" + PAGE_SIZE + "&offset=" + offset, new VKApi.Callback() {
            @Override public void success(JSONObject root) {
                if (!current(request, session)) return;
                try {
                    JSONObject response = root.getJSONObject("response");
                    JSONArray rows = response.getJSONArray("items");
                    int count = response.getInt("count");
                    if (count < 0 || count > MAX_COUNTRIES || rows.length() > PAGE_SIZE
                            || offset > count || (rows.length() == 0 && offset < count)) throw new IllegalStateException();
                    for (int i = 0; i < rows.length(); i++) {
                        Place item = place(rows.optJSONObject(i), false);
                        if (item != null && seen.add(item.id)) all.add(item);
                    }
                    int next = offset + rows.length();
                    if (next < count) {
                        loadCountries(context, query, requestedOffset, next, pages + 1, request, session, all, seen, callback);
                    } else {
                        cachedSession = session;
                        cachedCountries = new ArrayList<>(all);
                        deliverCountries(query, requestedOffset, cachedCountries, callback);
                    }
                } catch (Exception ignored) { callback.error(); }
            }
            @Override public void error(Exception ignored) { if (current(request, session)) callback.error(); }
        });
    }

    private static void deliverCountries(String query, int offset, List<Place> all, Callback callback) {
        String normalized = normalize(query);
        List<Place> matches = new ArrayList<>();
        for (Place place : all) if (normalize(place.title).contains(normalized)) matches.add(place);
        int start = Math.min(offset, matches.size());
        int end = Math.min(start + PAGE_SIZE, matches.size());
        callback.success(new Page(matches.subList(start, end), end, end < matches.size()));
    }

    void cities(Context context, long countryId, String query, int offset, Callback callback) {
        final int request = ++generation;
        final long session = Session.generation();
        if (countryId <= 0 || offset < 0 || offset > Integer.MAX_VALUE - PAGE_SIZE) { callback.error(); return; }
        String q = query == null ? "" : query.trim();
        String params = "country_id=" + countryId + "&need_all=1&count=" + PAGE_SIZE + "&offset=" + offset
                + (q.isEmpty() ? "" : "&q=" + Uri.encode(q));
        VKApi.get(context.getApplicationContext(), "database.getCities", params, new VKApi.Callback() {
            @Override public void success(JSONObject root) {
                if (!current(request, session)) return;
                try {
                    JSONObject response = root.getJSONObject("response");
                    JSONArray rows = response.getJSONArray("items");
                    int count = response.getInt("count");
                    if (count < 0 || rows.length() > PAGE_SIZE || offset > count
                            || rows.length() == 0 && offset < count) throw new IllegalStateException();
                    List<Place> result = new ArrayList<>();
                    for (int i = 0; i < rows.length(); i++) {
                        Place item = place(rows.optJSONObject(i), true);
                        if (item != null) result.add(item);
                    }
                    int next = offset + rows.length();
                    callback.success(new Page(result, next, rows.length() > 0 && next < count));
                } catch (Exception ignored) { callback.error(); }
            }
            @Override public void error(Exception ignored) { if (current(request, session)) callback.error(); }
        });
    }

    private boolean current(int request, long session) { return request == generation && session == Session.generation(); }
    private static String normalize(String value) {
        return value == null ? "" : value.trim().toLowerCase(Locale.ROOT).replace('ё', 'е');
    }
    private static Place place(JSONObject row, boolean city) {
        if (row == null) return null;
        long id = row.optLong("id", 0);
        String title = row.optString("title", "").trim();
        if (id <= 0 || id > Integer.MAX_VALUE || title.isEmpty() || "null".equals(title)) return null;
        String region = city ? row.optString("region", "").trim() : "";
        String area = city ? row.optString("area", "").trim() : "";
        if ("null".equals(region)) region = "";
        if ("null".equals(area)) area = "";
        String detail = region.isEmpty() ? area : area.isEmpty() || region.equals(area) ? region : region + ", " + area;
        return new Place(id, title, detail);
    }
}
