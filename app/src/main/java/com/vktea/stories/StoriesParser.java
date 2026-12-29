package com.vktea.stories;

import com.vktea.stories.StoryModels.Owner;
import com.vktea.stories.StoryModels.Story;
import com.vktea.stories.StoryModels.StoryFeed;

import org.json.JSONArray;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/** Разбирает ответ stories.get: истории сгруппированы по владельцам, рядом профили и сообщества. */
public final class StoriesParser {
    private StoriesParser() { }

    /** @return лента владельцев; пустая, если данных нет или ответ повреждён. */
    public static StoryFeed parse(JSONObject root) {
        JSONObject response = root == null ? null : root.optJSONObject("response");
        if (response == null) return new StoryFeed(Collections.<Owner>emptyList());
        Map<Long, JSONObject> profiles = byId(response.optJSONArray("profiles"));
        Map<Long, JSONObject> groups = byId(response.optJSONArray("groups"));
        List<Owner> owners = new ArrayList<>();
        JSONArray items = response.optJSONArray("items");
        int count = items == null ? 0 : items.length();
        for (int index = 0; index < count; index++) {
            // VK отдаёт либо массив историй на владельца, либо объект владельца со вложенным массивом.
            JSONArray bucket = items.optJSONArray(index);
            JSONObject holder = items.optJSONObject(index);
            if (bucket == null && holder != null) bucket = holder.optJSONArray("stories");
            if (bucket == null || bucket.length() == 0) continue;
            List<Story> stories = new ArrayList<>();
            long ownerId = 0;
            for (int at = 0; at < bucket.length(); at++) {
                JSONObject item = bucket.optJSONObject(at);
                if (item == null || item.optInt("is_deleted", 0) == 1) continue;
                Story story = story(item);
                if (story == null) continue;
                ownerId = story.ownerId;
                stories.add(story);
            }
            if (ownerId == 0 || stories.isEmpty()) continue;
            Collections.sort(stories, (a, b) -> Long.compare(a.date, b.date));
            JSONObject author = ownerId < 0 ? groups.get(-ownerId) : profiles.get(ownerId);
            if (author == null) author = holder;
            String name;
            if (author == null) name = "";
            else if (ownerId < 0) name = author.optString("name", "");
            else name = join(author.optString("first_name", ""), author.optString("last_name", ""));
            owners.add(new Owner(ownerId, name, author == null ? "" : author.optString("photo_100", ""),
                    ownerId < 0, stories));
        }
        return new StoryFeed(owners);
    }

    private static Story story(JSONObject item) {
        long id = item.optLong("id", 0);
        long ownerId = item.optLong("owner_id", 0);
        if (id == 0 || ownerId == 0) return null;
        String type = item.optString("type", StoryModels.PHOTO);
        boolean expired = item.optInt("is_expired", 0) == 1 || item.optInt("expired", 0) == 1;
        JSONObject photo = item.optJSONObject("photo");
        JSONObject video = item.optJSONObject("video");
        String photoUrl = null, preview = null, videoUrl = null, frame = null;
        long duration = 0;
        if (StoryModels.VIDEO.equals(type) && video != null) {
            videoUrl = videoUrl(video.optJSONObject("files"));
            frame = largest(video.optJSONArray("first_frame"));
            double seconds = video.optDouble("duration", 0);
            duration = Math.round(seconds * 1000);
        } else if (photo != null) {
            photoUrl = largest(photo.optJSONArray("sizes"));
            preview = preview(photo.optJSONArray("sizes"));
        }
        return new Story(id, ownerId, StoryModels.VIDEO.equals(type) ? StoryModels.VIDEO : StoryModels.PHOTO,
                item.optLong("date", 0), item.optInt("seen", 0) == 1, expired,
                item.isNull("access_key") ? null : item.optString("access_key"),
                photoUrl, preview, videoUrl, frame, duration);
    }

    /** Кофе выбирает старшее разрешение: для историй это оправдано, они показываются на весь экран. */
    static String videoUrl(JSONObject files) {
        if (files == null) return null;
        for (String key : new String[]{"mp4_1080", "mp4_720", "mp4_480", "mp4_360", "mp4_240"}) {
            String url = files.optString(key, "");
            if (!url.isEmpty()) return url;
        }
        return null;
    }

    static String largest(JSONArray sizes) {
        String best = null;
        int bestWidth = -1;
        int count = sizes == null ? 0 : sizes.length();
        for (int index = 0; index < count; index++) {
            JSONObject size = sizes.optJSONObject(index);
            if (size == null) continue;
            String url = size.optString("url", "");
            if (url.isEmpty()) continue;
            int width = size.optInt("width", 0);
            if (width > bestWidth) { bestWidth = width; best = url; }
        }
        return best;
    }

    /** Подложка под видео и размытый предпросмотр: первый размер не уже 320 пикселей. */
    static String preview(JSONArray sizes) {
        String fallback = null;
        int count = sizes == null ? 0 : sizes.length();
        for (int index = 0; index < count; index++) {
            JSONObject size = sizes.optJSONObject(index);
            if (size == null) continue;
            String url = size.optString("url", "");
            if (url.isEmpty()) continue;
            if (fallback == null) fallback = url;
            if (size.optInt("width", 0) >= 320) return url;
        }
        return fallback;
    }

    private static Map<Long, JSONObject> byId(JSONArray rows) {
        Map<Long, JSONObject> result = new HashMap<>();
        int count = rows == null ? 0 : rows.length();
        for (int index = 0; index < count; index++) {
            JSONObject row = rows.optJSONObject(index);
            if (row != null) result.put(row.optLong("id", 0), row);
        }
        return result;
    }

    private static String join(String first, String last) {
        if (first.isEmpty()) return last;
        if (last.isEmpty()) return first;
        return first + " " + last;
    }
}
