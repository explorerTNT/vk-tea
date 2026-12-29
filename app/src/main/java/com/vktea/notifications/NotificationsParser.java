package com.vktea.notifications;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import okhttp3.HttpUrl;

/** Parses the varying feedback shapes without trusting server-supplied destination URLs. */
final class NotificationsParser {
    static EventPage parse(JSONObject root) throws JSONException {
        JSONObject response = root.getJSONObject("response");
        JSONArray rows = response.getJSONArray("items");
        if (rows.length() > 100) throw new JSONException("Invalid page");
        Map<Long, Person> people = new HashMap<>();
        readPeople(response.optJSONArray("profiles"), false, people);
        readPeople(response.optJSONArray("groups"), true, people);
        List<NotificationEvent> events = new ArrayList<>();
        for (int i = 0; i < rows.length(); i++) {
            JSONObject row = rows.optJSONObject(i);
            if (row == null) continue;
            if ("notifications_unified_notification".equals(row.optString("inner_type", ""))) {
                NotificationEvent unified = unified(row, people);
                if (unified != null) events.add(unified);
                continue;
            }
            String type = row.optString("type", "");
            JSONObject feedback = row.optJSONObject("feedback");
            JSONObject parent = row.optJSONObject("parent");
            JSONObject first = feedback;
            int count = 0;
            if (feedback != null && feedback.optJSONArray("items") != null) {
                JSONArray actors = feedback.optJSONArray("items");
                count = Math.max(actors.length(), feedback.optInt("count", 0));
                first = actors.optJSONObject(0);
                if (first == null && actors.length() > 0) {
                    long id = actors.optLong(0, 0);
                    first = new JSONObject(); first.put("from_id", id);
                }
            }
            long actor = id(first, "from_id", "owner_id");
            Person person = people.get(actor);
            String name = person == null ? "" : person.name;
            String photo = person == null ? "" : person.photo;
            if (count > 1 && !name.isEmpty()) name += " и ещё " + (count - 1);
            String text = text(first, "text");
            JSONObject reply = row.optJSONObject("reply");
            if (text.isEmpty()) text = text(reply, "text");
            String parentText = text(parent, "text");
            if (parentText.isEmpty()) parentText = text(parent, "title");
            JSONObject wallParent = parent;
            if (("reply_comment".equals(type) || "like_comment".equals(type))
                    && parent != null && parent.optJSONObject("post") != null)
                wallParent = parent.optJSONObject("post");
            String url = (("reply_comment".equals(type) || "like_comment".equals(type)) && wallParent == parent)
                    ? "" : url(type, wallParent, feedback, actor);
            // Coffee uses feedback.id for comment notifications and parent.id for
            // likes to a comment. Grouped feedback IDs identify actors, not comments.
            long commentId = 0;
            if (("comment_post".equals(type) || "mention_comments".equals(type)
                    || "comment_photo".equals(type) || "mention_comment_photo".equals(type)
                    || ("reply_comment".equals(type) && wallParent != parent))
                    && feedback != null && feedback.optJSONArray("items") == null)
                commentId = Math.max(0, feedback.optLong("id", feedback.optLong("cid", 0)));
            else if ("like_comment".equals(type) && parent != null && parent.optJSONObject("post") != null)
                commentId = Math.max(0, parent.optLong("id", 0));
            // Legacy photo/video notifications carry a key on the parent object, rather than
            // a complete action URL. Keep it as metadata, never synthesise it into a web link.
            boolean mediaParent = type.equals("comment_photo") || type.equals("like_photo")
                    || type.equals("copy_photo") || type.equals("mention_comment_photo")
                    || type.equals("comment_video") || type.equals("like_video")
                    || type.equals("copy_video") || type.equals("mention_comment_video");
            String accessKey = mediaParent ? NotificationTarget.safeAccessKey(text(parent, "access_key")) : "";
            events.add(new NotificationEvent(type, row.optLong("date", 0), name, photo, text, parentText, url, accessKey, commentId));
        }
        String next = response.optString("next_from", "");
        if (next.length() > 4096) throw new JSONException("Invalid cursor");
        return new EventPage(events, next, response.optLong("last_viewed", 0));
    }
    /**
     * Unified-формат (VK отдаёт его теперь всегда):
     * header = "Сообщество '''[club123|Имя]''' опубликовало запись [url|заголовок]",
     * footer = "{date}" или текст, action.url = цель перехода.
     */
    private static NotificationEvent unified(JSONObject row, Map<Long, Person> people) {
        String header = plain(row.optString("header", ""));
        String footer = plain(row.optString("footer", ""));
        if (header.isEmpty() && footer.isEmpty()) return null;
        String actor = firstLinkTitle(row.optString("header", ""));
        // Аватар берём у автора из заголовка ([club1|Имя] или [id1|Имя]); иначе его выдаёт адрес цели.
        long actorId = firstLinkId(row.optString("header", ""));
        JSONObject action = row.optJSONObject("action");
        String candidate = action == null ? "" : action.optString("url", "");
        if (actorId == 0) actorId = ownerFromUrl(candidate);
        Person person = people.get(actorId);
        if (actor.isEmpty() && person != null) actor = person.name;
        String photo = person == null ? "" : person.photo;
        // текст = header без ведущей ссылки на автора (иначе дублируется с именем)
        String text = header;
        if (!actor.isEmpty() && header.contains(actor)) {
            int at = header.indexOf(actor);
            text = (header.substring(0, at) + header.substring(at + actor.length())).replaceAll("\\s{2,}", " ").trim();
        }
        String parent = footer.equals("{date}") ? "" : footer;
        String url = "";
        HttpUrl parsed = NotificationTarget.safeUrl(candidate);
        if (parsed != null) url = parsed.toString();
        return new NotificationEvent(row.optString("icon_type", "unified"),
                row.optLong("date", 0), actor, photo, text, parent, url);
    }

    private static final java.util.regex.Pattern LINK_ID =
            java.util.regex.Pattern.compile("\\[(?:club|public|event|id)(-?\\d+)\\|");
    private static final java.util.regex.Pattern URL_OWNER =
            java.util.regex.Pattern.compile("vk\\.com/(?:wall|photo|video|topic|clip)(-?\\d+)_");

    /** Идентификатор автора: у сообществ он отрицательный, как во всех ответах VK. */
    static long firstLinkId(String value) {
        java.util.regex.Matcher link = LINK_ID.matcher(value);
        if (!link.find()) return 0;
        long id = Long.parseLong(link.group(1));
        return link.group().startsWith("[id") ? id : -Math.abs(id);
    }

    static long ownerFromUrl(String value) {
        java.util.regex.Matcher owner = URL_OWNER.matcher(value == null ? "" : value);
        return owner.find() ? Long.parseLong(owner.group(1)) : 0;
    }

    /** Убирает разметку: '''жирный''', [id|текст] -> текст. */
    private static String plain(String value) {
        return value.replaceAll("'''", "").replaceAll("\\[[^|\\]]+\\|([^\\]]+)\\]", "$1").trim();
    }

    private static String firstLinkTitle(String value) {
        java.util.regex.Matcher link =
                java.util.regex.Pattern.compile("\\[[^|\\]]+\\|([^\\]]+)\\]").matcher(value);
        return link.find() ? link.group(1) : "";
    }

    private static void readPeople(JSONArray rows, boolean group, Map<Long, Person> people) {
        if (rows == null) return;
        for (int i = 0; i < rows.length(); i++) {
            JSONObject row = rows.optJSONObject(i); if (row == null) continue;
            long id = row.optLong("id", 0); if (id <= 0) continue;
            String name = group ? text(row, "name") : (text(row, "first_name") + " " + text(row, "last_name")).trim();
            String photo = safePhoto(text(row, "photo_100"));
            if (photo.isEmpty()) photo = safePhoto(text(row, "photo_50"));
            people.put(group ? -id : id, new Person(name, photo));
        }
    }
    private static long id(JSONObject value, String first, String second) {
        if (value == null) return 0;
        long result = value.optLong(first, 0); return result != 0 ? result : value.optLong(second, 0);
    }
    private static String text(JSONObject value, String key) {
        if (value == null || value.isNull(key)) return "";
        Object field = value.opt(key); return field instanceof String ? (String) field : "";
    }
    private static String safePhoto(String value) {
        HttpUrl parsed = HttpUrl.parse(value);
        return parsed != null && parsed.isHttps() && parsed.username().isEmpty() && parsed.password().isEmpty() ? parsed.toString() : "";
    }
    private static String url(String type, JSONObject parent, JSONObject feedback, long actor) {
        if ((type.equals("follow") || type.equals("friend_accepted")) && actor != 0)
            return "https://vk.com/" + (actor > 0 ? "id" + actor : "club" + -actor);
        JSONObject target = parent;
        String prefix = "";
        switch (type) {
            case "mention": case "wall": case "wall_publish": target = feedback; prefix = "wall"; break;
            case "mention_comments": case "comment_post": case "like_post": case "copy_post": case "like_comment": prefix = "wall"; break;
            // The caller only passes this type when it found an explicit parent.post.
            case "reply_comment": prefix = "wall"; break;
            case "comment_photo": case "like_photo": case "copy_photo": case "mention_comment_photo": prefix = "photo"; break;
            case "comment_video": case "like_video": case "copy_video": case "mention_comment_video": prefix = "video"; break;
            case "reply_topic": prefix = "topic"; break;
            default: return "";
        }
        long owner = id(target, "owner_id", "to_id"), object = target == null ? 0 : target.optLong("id", 0);
        if (owner == 0 || object <= 0) return "";
        return "https://vk.com/" + prefix + owner + "_" + object;
    }
    private static final class Person {
        final String name, photo;
        Person(String name, String photo) { this.name = name; this.photo = photo; }
    }
}
