package com.vktea.util;

import android.app.Activity;
import android.content.ActivityNotFoundException;
import android.content.Context;
import android.content.Intent;
import android.net.Uri;
import android.widget.Toast;

import androidx.browser.customtabs.CustomTabsIntent;

import com.vktea.MainActivity;
import com.vktea.R;
import com.vktea.api.VKApi;
import com.vktea.auth.AuthWebViewActivity;
import com.vktea.feed.PostActivity;
import com.vktea.feed.VideoPlayerActivity;
import com.vktea.msg.ChatActivity;

import org.json.JSONObject;

import java.util.Arrays;
import java.util.HashSet;
import java.util.Locale;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Ссылки из текстов: объекты VK открываются нативно, прочие страницы VK - встроенным WebView,
 * внешние ссылки - браузером. Никогда не бросает исключений: ссылка без обработчика не должна
 * ронять приложение (issue #1).
 */
public final class Links {
    private Links() {}

    public enum Kind { PROFILE, POST, VIDEO, CHAT, SHORT_NAME, WEB }

    /** Разобранная ссылка; поля имеют смысл только для своего {@link #kind}. */
    public static final class Target {
        public final Kind kind;
        public final long ownerId;   // PROFILE (сообщество - отрицательный), POST, VIDEO, CHAT (peer_id)
        public final long itemId;    // POST: id записи, VIDEO: id видео
        public final long commentId; // POST: комментарий, к которому нужно перейти (0 - нет)
        public final String url;     // WEB: нормализованный адрес
        public final boolean vkPage; // WEB: страница VK, открывать встроенным WebView
        public final String name;    // SHORT_NAME: короткое имя

        private Target(Kind kind, long ownerId, long itemId, long commentId,
                       String url, boolean vkPage, String name) {
            this.kind = kind;
            this.ownerId = ownerId;
            this.itemId = itemId;
            this.commentId = commentId;
            this.url = url;
            this.vkPage = vkPage;
            this.name = name;
        }

        static Target profile(long ownerId) { return new Target(Kind.PROFILE, ownerId, 0, 0, null, false, null); }
        static Target post(long ownerId, long postId, long commentId) { return new Target(Kind.POST, ownerId, postId, commentId, null, false, null); }
        static Target video(long ownerId, long videoId) { return new Target(Kind.VIDEO, ownerId, videoId, 0, null, false, null); }
        static Target chat(long peerId) { return new Target(Kind.CHAT, peerId, 0, 0, null, false, null); }
        static Target shortName(String name) { return new Target(Kind.SHORT_NAME, 0, 0, 0, null, false, name); }
        static Target web(String url, boolean vkPage) { return new Target(Kind.WEB, 0, 0, 0, url, vkPage, null); }
    }

    private static final Pattern OBJECT = Pattern.compile(
            "^(id|club|public|event|wall|video|photo|topic|page|note|app|album|im|write)(-?\\d+)?(?:_(-?\\d+))?$",
            Pattern.CASE_INSENSITIVE);
    private static final Pattern REPLY = Pattern.compile("(?:^|&)reply=(\\d+)(?=&|$)");
    private static final Pattern SEL = Pattern.compile("(?:^|&)sel=(c?)(-?\\d+)(?=&|$)");
    private static final Pattern AWAY_TO = Pattern.compile("(?:^|&)to=([^&]+)");
    private static final Pattern OVERLAY = Pattern.compile("(?:^|&)[wz]=([^&]+)");
    private static final Pattern SHORT_NAME = Pattern.compile("[A-Za-z][A-Za-z0-9_.-]*");
    private static final Set<String> VK_HOSTS = new HashSet<>(Arrays.asList(
            "vk.com", "m.vk.com", "new.vk.com", "vkontakte.ru", "m.vkontakte.ru", "vk.me"));
    private static final Set<String> SCHEMES = new HashSet<>(Arrays.asList(
            "http", "https", "tel", "mailto", "market", "geo", "ftp", "ftps", "magnet", "intent"));
    private static final Set<String> SERVICE_PAGES = new HashSet<>(Arrays.asList(
            "feed", "fave", "mail", "search", "settings", "support", "stickers", "apps", "dev", "gifts", "calendar",
            "friends", "groups", "videos", "audios", "audio", "photos", "albums", "docs", "board", "market", "login",
            "join", "restore", "away", "faq", "wiki", "pages", "notes", "edit"));
    private static final String TAIL = ".,;:!?)]}\"'";

    /** Чистый разбор ссылки без обращения к платформе; null для пустой строки. */
    public static Target resolve(String raw) {
        if (raw == null) return null;
        String link = raw.trim();
        if (link.isEmpty()) return null;
        if (link.startsWith("//")) link = "https:" + link;
        Uri uri = Uri.parse(link);
        String scheme = uri.getScheme() == null ? "" : uri.getScheme().toLowerCase(Locale.ROOT);
        boolean web = "http".equals(scheme) || "https".equals(scheme);
        if (!scheme.isEmpty() && !web) {
            if (SCHEMES.contains(scheme)) return Target.web(link, false);
            int colon = link.indexOf(':');
            link = colon > 0 ? link.substring(0, colon) : link; // [id123:bp456|Имя] из комментариев в обсуждениях
        }
        if (web) {
            String host = uri.getHost() == null ? "" : uri.getHost().toLowerCase(Locale.ROOT);
            if (!VK_HOSTS.contains(host)) return Target.web(stripTail(link), false);
            String query = uri.getQuery() == null ? "" : uri.getQuery();
            String away = queryParam(query, AWAY_TO);
            // Значение приходит в зашифрованном виде (https%3A%2F%2F...), браузеру нужен адрес как есть.
            if (away != null && !away.isEmpty()) return Target.web(Uri.decode(away).trim(), false);
            String overlay = queryParam(query, OVERLAY);
            if (overlay != null && !overlay.isEmpty()) return resolveObject(overlay, link);
            String path = uri.getPath() == null ? "" : uri.getPath();
            path = path.startsWith("/") ? path.substring(1) : path;
            return resolveObject(query.isEmpty() ? path : path + "?" + query, link);
        }
        return resolveObject(link, "https://m.vk.com/" + Uri.encode(link, "/?&=%._-"));
    }

    private static Target resolveObject(String body, String fallback) {
        int question = body.indexOf('?');
        String head = question < 0 ? body : body.substring(0, question);
        String query = question < 0 ? "" : body.substring(question + 1);
        Matcher m = OBJECT.matcher(head);
        if (m.matches()) {
            long id = parse(m.group(2));
            long sub = parse(m.group(3));
            switch (m.group(1).toLowerCase(Locale.ROOT)) {
                case "id":
                    return id != 0 ? Target.profile(id) : Target.web(fallback, true);
                case "club":
                case "public":
                case "event":
                    return id != 0 ? Target.profile(-Math.abs(id)) : Target.web(fallback, true);
                case "wall":
                    if (id != 0 && sub != 0) return Target.post(id, sub, parse(queryParam(query, REPLY)));
                    return id != 0 ? Target.profile(id) : Target.web(fallback, true);
                case "video":
                    return id != 0 && sub != 0 ? Target.video(id, sub) : Target.web(fallback, true);
                case "im": {
                    Matcher sel = SEL.matcher(query);
                    if (sel.find()) return Target.chat(parse(sel.group(2)) + ("c".equals(sel.group(1)) ? 2_000_000_000L : 0));
                    return Target.web(fallback, true);
                }
                case "write":
                    return id != 0 ? Target.chat(id) : Target.web(fallback, true);
                default:
                    return Target.web(fallback, true);
            }
        }
        // Одно слово без служебного префикса - короткое имя пользователя или сообщества.
        if (SHORT_NAME.matcher(head).matches() && !SERVICE_PAGES.contains(head.toLowerCase(Locale.ROOT))) {
            return Target.shortName(head);
        }
        return Target.web(fallback, true);
    }

    /** Открывает ссылку; false, только если не нашлось ни одного способа. */
    public static boolean open(Context context, String raw) {
        Target target = resolve(raw);
        if (target == null) return false;
        boolean started;
        try {
            switch (target.kind) {
                case PROFILE:
                    started = start(context, new Intent(context, MainActivity.class)
                            .putExtra(MainActivity.EXTRA_OPEN_PROFILE, target.ownerId));
                    break;
                case POST:
                    PostActivity.startById(context, target.ownerId, target.itemId, target.commentId);
                    started = true;
                    break;
                case VIDEO:
                    VideoPlayerActivity.start(context, target.ownerId, target.itemId);
                    started = true;
                    break;
                case CHAT:
                    started = start(context, new Intent(context, ChatActivity.class)
                            .putExtra(ChatActivity.EXTRA_PEER_ID, target.ownerId));
                    break;
                case SHORT_NAME:
                    resolveScreenName(context, target.name);
                    return true;
                default:
                    started = target.vkPage ? inApp(context, target.url) : external(context, target.url);
            }
        } catch (ActivityNotFoundException | SecurityException e) {
            started = false;
        }
        if (!started) Toast.makeText(context, R.string.documents_no_handler, Toast.LENGTH_SHORT).show();
        return started;
    }

    /** Клик по внешней ссылке; подменяется в тестах, чтобы сымитировать отсутствие браузера. */
    interface Browser {
        void open(Context context, Uri uri);
    }

    static volatile Browser browser =
            (context, uri) -> new CustomTabsIntent.Builder().build().launchUrl(context, uri);

    /** Внешняя ссылка: вкладка браузера, без браузера - встроенный WebView. */
    private static boolean external(Context context, String url) {
        try {
            browser.open(context, Uri.parse(url));
            return true;
        } catch (ActivityNotFoundException | SecurityException ignored) {
            return inApp(context, url);
        }
    }

    private static boolean inApp(Context context, String url) {
        return start(context, new Intent(context, AuthWebViewActivity.class).setData(Uri.parse(url)));
    }

    private static boolean start(Context context, Intent intent) {
        if (!(context instanceof Activity)) intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
        try {
            context.startActivity(intent);
            return true;
        } catch (ActivityNotFoundException | SecurityException e) {
            return false;
        }
    }

    private static void resolveScreenName(Context context, String name) {
        String fallback = "https://m.vk.com/" + name;
        VKApi.get(context, "utils.resolveScreenName", "screen_name=" + Uri.encode(name), new VKApi.Callback() {
            @Override public void success(JSONObject response) {
                JSONObject object = response == null ? null : response.optJSONObject("response");
                String type = object == null ? "" : object.optString("type", "");
                long id = object == null ? 0 : object.optLong("object_id", 0);
                if (id != 0 && "user".equals(type)) openProfile(context, id);
                else if (id != 0 && "group".equals(type)) openProfile(context, -id);
                else inApp(context, fallback);
            }
            @Override public void error(Exception e) { inApp(context, fallback); }
        });
    }

    private static void openProfile(Context context, long ownerId) {
        start(context, new Intent(context, MainActivity.class).putExtra(MainActivity.EXTRA_OPEN_PROFILE, ownerId));
    }

    private static String queryParam(String query, Pattern pattern) {
        Matcher m = pattern.matcher(query);
        return m.find() ? m.group(m.groupCount()) : null;
    }

    private static long parse(String digits) {
        if (digits == null) return 0;
        try {
            return Long.parseLong(digits);
        } catch (NumberFormatException e) {
            return 0;
        }
    }

    /** Отрезает замыкающую пунктуацию, которую regex ссылок цепляет вместе с адресом. */
    private static String stripTail(String url) {
        String result = url;
        while (result.length() > 8 && TAIL.indexOf(result.charAt(result.length() - 1)) >= 0) {
            char last = result.charAt(result.length() - 1);
            if (last == ')' && count(result, '(') >= count(result, ')')) break;
            if (last == ']' && count(result, '[') >= count(result, ']')) break;
            result = result.substring(0, result.length() - 1);
        }
        return result;
    }

    private static int count(String text, char c) {
        int count = 0;
        for (int i = 0; i < text.length(); i++) if (text.charAt(i) == c) count++;
        return count;
    }
}
