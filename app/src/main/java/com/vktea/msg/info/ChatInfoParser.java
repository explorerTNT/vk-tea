package com.vktea.msg.info;

import com.vktea.feed.PostPhoto;
import com.vktea.msg.ChatHistoryParser;
import com.vktea.msg.ChatMessage;
import com.vktea.msg.info.ChatInfoModels.ChatInfo;
import com.vktea.msg.info.ChatInfoModels.Material;
import com.vktea.msg.info.ChatInfoModels.Member;
import com.vktea.msg.info.ChatInfoModels.Members;
import com.vktea.msg.info.ChatInfoModels.Page;
import com.vktea.msg.info.ChatInfoModels.Person;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** Чистый разбор ответов VK: без сети и Android. Отсутствующие поля не ломают экран. */
public final class ChatInfoParser {
    private ChatInfoParser() { }

    /** messages.getConversationsById (extended=1): беседа либо личная переписка. */
    public static ChatInfo info(JSONObject root, long peerId) throws JSONException {
        JSONObject response = root.getJSONObject("response");
        JSONArray items = response.optJSONArray("items");
        if (items == null) throw new JSONException("items are missing");
        JSONObject settings = null;
        boolean found = false;
        for (int index = 0; index < items.length(); index++) {
            JSONObject item = items.optJSONObject(index);
            JSONObject peer = item == null ? null : item.optJSONObject("peer");
            if (peer == null || peer.optLong("id") != peerId) continue;
            found = true;
            settings = item.optJSONObject("chat_settings");
            break;
        }
        if (!found) throw new JSONException("conversation is missing");
        if (settings == null) {
            Person person = person(response, peerId);
            return new ChatInfo(peerId, person.name, person.photo, "in", 2, false, false,
                    Collections.<Long>emptyList());
        }
        List<Long> admins = new ArrayList<>();
        JSONArray adminIds = settings.optJSONArray("admin_ids");
        if (adminIds != null) for (int index = 0; index < adminIds.length(); index++) {
            long id = adminIds.optLong(index, 0);
            if (id != 0) admins.add(id);
        }
        return new ChatInfo(peerId, string(settings, "title"), chatPhoto(settings.optJSONObject("photo")),
                string(settings, "state", "in"), settings.optInt("members_count", 0),
                flag(settings, "is_admin"), flag(settings, "is_owned"), admins);
    }

    /** Одна страница messages.getConversationMembers (extended=1). */
    public static Members members(JSONObject root) throws JSONException {
        JSONObject response = root.getJSONObject("response");
        JSONArray rows = response.optJSONArray("items");
        if (rows == null) throw new JSONException("items are missing");
        Map<Long, Person> people = people(response);
        List<Member> items = new ArrayList<>();
        for (int index = 0; index < rows.length(); index++) {
            JSONObject row = rows.optJSONObject(index);
            if (row == null) continue;
            long id = row.optLong("member_id", 0);
            if (id == 0 || id == Long.MIN_VALUE) continue;
            Person person = people.get(id);
            items.add(new Member(id, person == null ? (id < 0 ? "Сообщество" : "Пользователь")
                    : person.name, person == null ? "" : person.photo,
                    flag(row, "is_admin"), flag(row, "is_owner"), person != null && person.online,
                    row.optLong("invited_by", 0)));
        }
        return new Members(items, people, response.optInt("count", items.size()), false);
    }

    /** Склеивает страницы участников; повторяющиеся анкеты остаются в первом экземпляре. */
    public static Members merge(Members base, Members page) {
        if (base == null) return page;
        LinkedHashMap<Long, Member> byId = new LinkedHashMap<>();
        for (Member member : base.items) byId.put(member.id, member);
        for (Member member : page.items) byId.putIfAbsent(member.id, member);
        Map<Long, Person> people = new LinkedHashMap<>(base.people);
        people.putAll(page.people);
        return new Members(new ArrayList<>(byId.values()), people, Math.max(base.count, page.count),
                base.truncated || page.truncated);
    }

    /** VK не всегда помечает создателя в списке: права из chat_settings надёжнее. */
    public static Members withOwner(Members members, long userId) {
        if (userId == 0 || members.byId(userId) == null) return members;
        for (Member member : members.items) if (member.owner) return members;
        List<Member> items = new ArrayList<>();
        for (Member member : members.items) {
            items.add(member.id == userId
                    ? new Member(member.id, member.name, member.photo, true, true, member.online, member.invitedBy)
                    : member);
        }
        return new Members(items, members.people, members.count, members.truncated);
    }

    /** Порядок списка: создатель, затем администраторы, затем остальные в порядке VK. */
    public static Members ordered(Members members) {
        List<Member> owner = new ArrayList<>(), admins = new ArrayList<>(), rest = new ArrayList<>();
        for (Member member : members.items) {
            if (member.owner) owner.add(member);
            else if (member.admin) admins.add(member);
            else rest.add(member);
        }
        owner.addAll(admins);
        owner.addAll(rest);
        return new Members(owner, members.people, members.count, members.truncated);
    }

    /** messages.getHistoryAttachments. @param material тип экрана (PHOTO, VIDEO, AUDIO, FILE или LINK). */
    public static Page<Material> materials(JSONObject root, String material) throws JSONException {
        JSONObject response = root.getJSONObject("response");
        JSONArray rows = response.optJSONArray("items");
        if (rows == null) throw new JSONException("items are missing");
        List<Material> items = new ArrayList<>();
        for (int index = 0; index < rows.length(); index++) {
            JSONObject row = rows.optJSONObject(index);
            JSONObject attachment = row == null ? null : row.optJSONObject("attachment");
            Material item = attachment == null ? null : material(attachment, row.optInt("message_id", 0));
            if (item != null && material.equals(item.type)) items.add(item);
        }
        String next = string(response, "next_from");
        return new Page<>(items, -1, next, !next.isEmpty());
    }

    /** messages.search внутри переписки; результат читается от новых к старым. */
    public static Page<ChatMessage> search(JSONObject root, long peerId, int offset) {
        JSONObject response = root.optJSONObject("response");
        if (response == null) response = root;
        JSONArray rows = response.optJSONArray("items");
        int raw = rows == null ? 0 : rows.length();
        List<ChatMessage> found = new ArrayList<>(ChatHistoryParser.parse(response, peerId));
        Collections.reverse(found);
        int count = response.optInt("count", found.size());
        boolean more = raw > 0 && (count < 0 || offset + raw < count);
        return new Page<>(found, count, "", more);
    }

    /** Вложение из attachment.type + attachment.<type>; null, если тип экрану не знаком. */
    static Material material(JSONObject attachment, int messageId) {
        String kind = string(attachment, "type");
        JSONObject body = attachment.optJSONObject(kind);
        if (body == null) return null;
        long id = body.optLong("id", 0), owner = body.optLong("owner_id", 0);
        String accessKey = string(body, "access_key");
        long date = body.optLong("date", 0);
        switch (kind) {
            case "photo": {
                String thumb = gridPhoto(body);
                int[] size = largest(body);
                return new Material(ChatInfoModels.PHOTO, id, owner, messageId, date, 0, 0, size[0], size[1],
                        "", "", PostPhoto.bestUrl(body), thumb, accessKey, "");
            }
            case "video": {
                String thumb = first(body, "photo_320", "photo_160", "photo_130", "photo_640", "photo_800", "photo_720");
                return new Material(ChatInfoModels.VIDEO, id, owner, messageId, date, 0,
                        body.optInt("duration", 0), body.optInt("width", 0), body.optInt("height", 0),
                        string(body, "title"), "", "", thumb, accessKey, "");
            }
            case "audio": {
                return new Material(ChatInfoModels.AUDIO, id, owner, messageId, date, 0,
                        body.optInt("duration", 0), 0, 0, string(body, "title"), string(body, "artist"),
                        string(body, "url"), "", accessKey, "");
            }
            case "link": {
                JSONObject photo = body.optJSONObject("photo");
                return new Material(ChatInfoModels.LINK, 0, 0, messageId, 0, 0, 0, 0, 0,
                        string(body, "title"), string(body, "description"), string(body, "url"),
                        photo == null ? "" : gridPhoto(photo), "", "");
            }
            case "doc": {
                // 8 - голосовые и граффити: это не файлы, их экран показывает в чате.
                if (body.optInt("type", 0) == 8) return null;
                String thumb = "";
                int[] size = new int[0];
                JSONObject preview = body.optJSONObject("preview");
                if (preview != null) {
                    JSONObject photo = preview.optJSONObject("photo");
                    if (photo != null) {
                        thumb = gridPhoto(photo);
                        int[] measured = largest(photo);
                        if (measured[0] > 0 && measured[1] > 0) size = measured;
                    }
                }
                return new Material(ChatInfoModels.FILE, id, owner, messageId, date, body.optLong("size", 0),
                        0, size.length > 0 ? size[0] : body.optInt("width", 0),
                        size.length > 0 ? size[1] : body.optInt("height", 0), string(body, "title"), "",
                        string(body, "url"), thumb, accessKey, string(body, "ext"));
            }
            default: return null;
        }
    }

    /** Обложка беседы. */
    static String chatPhoto(JSONObject photo) {
        return photo == null ? "" : first(photo, "photo_200", "photo_100", "photo_50");
    }

    /** Квадратная ячейка сетки: хватает размера от 300 px по большей стороне, иначе самый большой. */
    static String gridPhoto(JSONObject photo) {
        if (photo == null) return "";
        JSONArray sizes = photo.optJSONArray("sizes");
        if (sizes != null) {
            JSONObject enough = null, largest = null;
            for (int index = 0; index < sizes.length(); index++) {
                JSONObject size = sizes.optJSONObject(index);
                if (size == null || string(size, "url").isEmpty()) continue;
                if (largest == null || area(size) > area(largest)) largest = size;
                if (enough == null && Math.max(size.optInt("width", 0), size.optInt("height", 0)) >= 300)
                    enough = size;
            }
            if (enough != null) return string(enough, "url");
            return largest == null ? "" : string(largest, "url");
        }
        return first(photo, "photo_604", "photo_130", "photo_75", "photo_50");
    }

    private static int[] largest(JSONObject photo) {
        int width = 0, height = 0;
        JSONArray sizes = photo.optJSONArray("sizes");
        if (sizes != null) {
            JSONObject largest = null;
            for (int index = 0; index < sizes.length(); index++) {
                JSONObject size = sizes.optJSONObject(index);
                if (size != null && (largest == null || area(size) > area(largest))) largest = size;
            }
            if (largest != null) {
                width = largest.optInt("width", 0);
                height = largest.optInt("height", 0);
            }
        }
        return new int[]{Math.max(0, width), Math.max(0, height)};
    }

    private static long area(JSONObject size) {
        return (long) Math.max(0, size.optInt("width", 0)) * Math.max(0, size.optInt("height", 0));
    }

    private static Person person(JSONObject response, long id) throws JSONException {
        JSONArray profiles = response.optJSONArray("profiles");
        if (profiles != null) for (int index = 0; index < profiles.length(); index++) {
            JSONObject row = profiles.optJSONObject(index);
            if (row != null && row.optLong("id", 0) == id) return user(row);
        }
        JSONArray groups = response.optJSONArray("groups");
        if (groups != null && id < 0) for (int index = 0; index < groups.length(); index++) {
            JSONObject row = groups.optJSONObject(index);
            long groupId = row == null ? 0 : row.optLong("id", 0);
            if (groupId != 0 && -Math.abs(groupId) == id) return community(row);
        }
        throw new JSONException("peer is missing");
    }

    private static Map<Long, Person> people(JSONObject response) {
        Map<Long, Person> people = new LinkedHashMap<>();
        JSONArray profiles = response.optJSONArray("profiles");
        if (profiles != null) for (int index = 0; index < profiles.length(); index++) {
            JSONObject row = profiles.optJSONObject(index);
            long id = row == null ? 0 : row.optLong("id", 0);
            if (id != 0) people.put(id, user(row));
        }
        JSONArray groups = response.optJSONArray("groups");
        if (groups != null) for (int index = 0; index < groups.length(); index++) {
            JSONObject row = groups.optJSONObject(index);
            long id = row == null ? 0 : row.optLong("id", 0);
            if (id != 0 && id != Long.MIN_VALUE) people.put(-Math.abs(id), community(row));
        }
        return people;
    }

    private static Person user(JSONObject row) {
        return new Person(row.optLong("id", 0),
                (string(row, "first_name") + " " + string(row, "last_name")).trim(),
                first(row, "photo_100", "photo_200", "photo_50"), row.optInt("sex", 0), flag(row, "online"));
    }

    private static Person community(JSONObject row) {
        long id = row.optLong("id", 0);
        return new Person(-Math.abs(id), string(row, "name", "Сообщество"),
                first(row, "photo_100", "photo_200", "photo_50"), 0, false);
    }

    static boolean flag(JSONObject object, String key) {
        if (object == null) return false;
        Object value = object.opt(key);
        if (value instanceof Boolean) return (Boolean) value;
        if (value instanceof Number) return ((Number) value).intValue() == 1;
        return "1".equals(value) || "true".equals(value);
    }

    /** VK присылает null и пустые строки как разные значения: unusable - всегда пустая строка. */
    static String string(JSONObject object, String key) { return string(object, key, ""); }

    static String string(JSONObject object, String key, String fallback) {
        Object value = object == null ? null : object.opt(key);
        if (value instanceof String && !((String) value).trim().isEmpty()) return ((String) value).trim();
        return fallback;
    }

    private static String first(JSONObject object, String... keys) {
        for (String key : keys) {
            String value = string(object, key);
            if (!value.isEmpty()) return value;
        }
        return "";
    }
}
