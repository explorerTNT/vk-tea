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

    public enum Kind { PROFILE, POST, VIDEO, CHAT, SHORT_NAME, WEB, HASHTAG }

    /** Разобранная ссылка; поля имеют смысл только для своего {@link #kind}. */
    public static final class Target {
        public final Kind kind;
        public final long ownerId;   // PROFILE (сообщество - отрицательный), POST, VIDEO, CHAT (peer_id)
        public final long itemId;    // POST: id записи, VIDEO: id видео
        public final long commentId; // POST: комментарий, к которому нужно перейти (0 - нет)
        public final String url;     // WEB: нормализованный адрес
        public final boolean vkPage; // WEB: страница VK, открывать встроенным WebView
        public final String name;    // SHORT_NAME: короткое имя; HASHTAG: хэштег без решётки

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
        static Target hashtag(String tag) { return new Target(Kind.HASHTAG, 0, 0, 0, null, false, tag); }
        static Target web(String url, boolean vkPage) { return new Target(Kind.WEB, 0, 0, 0, url, vkPage, null); }
    }

    private static final Pattern TAG_QUERY = Pattern.compile("(?:^|&)c\\[q\\]=([^&]+)");

    private static final Pattern OBJECT = Pattern.compile(
            "^(id|club|public|event|wall|video|photo|topic|page|note|app|album|im|write)(-?\\d+)?(?:_(-?\\d+))?$",
            Pattern.CASE_INSENSITIVE);
    private static final Pattern REPLY = Pattern.compile("(?:^|&)reply=(\\d+)(?=&|$)");
    private static final Pattern SEL = Pattern.compile("(?:^|&)sel=(c?)(-?\\d+)(?=&|$)");
    private static final Pattern AWAY_TO = Pattern.compile("(?:^|&)to=([^&]+)");
    private static final Pattern OVERLAY = Pattern.compile("(?:^|&)[wz]=([^&]+)");
    private static final Pattern SHORT_NAME = Pattern.compile("[A-Za-z][A-Za-z0-9_.-]*");
    private static final Set<String> VK_HOSTS = new HashSet<>(Arrays.asList(
            "vk.com", "m.vk.com", "new.vk.com", "vkontakte.ru", "m.vkontakte.ru", "vk.me",
            // vk.ru - тот же ВКонтакте под новым доменом; записи и профили открываются в приложении.
            "vk.ru", "m.vk.ru", "new.vk.ru"));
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
            // Хэштег из поиска VK открываем своей лентой, а не веб-страницей.
            String tag = hashtagOf(uri, query);
            if (tag != null) return Target.hashtag(tag);
            String away = queryParam(query, AWAY_TO);
            // Значение приходит в зашифрованном виде (https%3A%2F%2F...), браузеру нужен адрес как есть.
            if (away != null && !away.isEmpty()) return Target.web(Uri.decode(away).trim(), false);
            String overlay = queryParam(query, OVERLAY);
            if (overlay != null && !overlay.isEmpty()) return resolveObject(overlay, link);
            String path = uri.getPath() == null ? "" : uri.getPath();
            path = path.startsWith("/") ? path.substring(1) : path;
            return resolveObject(query.isEmpty() ? path : path + "?" + query, link);
        }
        // Адрес без схемы («example.org/news/...») - внешний сайт, а не страница VK.
        String lower = link.toLowerCase(Locale.ROOT);
        for (String host : VK_HOSTS) {
            if (lower.equals(host) || lower.startsWith(host + "/")) return resolve("https://" + link);
        }
        if (BARE_SITE.matcher(link).matches()) return Target.web("https://" + stripTail(link), false);
        return resolveObject(link, "https://m.vk.com/" + Uri.encode(link, "/?&=%._-"));
    }

    /** Адрес без схемы: домен из нескольких частей с зоной из 2-24 букв, возможно с путём. У коротких имён VK точек нет. */
    private static final Pattern BARE_SITE = Pattern.compile(
            "^(?:[a-z0-9][a-z0-9-]*\\.)+[a-z\\u0400-\\u04FF]{2,24}(?:[/?#][^\\s]*)?$",
            Pattern.CASE_INSENSITIVE | Pattern.UNICODE_CASE);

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
        // Журнал для диагностики: какой адрес пришёл из текста и куда он разрешён.
        android.util.Log.d("VKTea", "link " + raw + " -> " + target.kind + " "
                + (target.url != null ? target.url : target.name != null ? target.name
                : String.valueOf(target.ownerId)));
        com.vktea.util.AppLog.log("links", raw + " -> " + target.kind);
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
                case HASHTAG:
                    started = start(context, new Intent(context, com.vktea.feed.TagFeedActivity.class)
                            .putExtra(com.vktea.feed.TagFeedActivity.EXTRA_TAG, target.name));
                    break;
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

    static volatile Browser browser = (context, uri) -> {
        // Без явного пакета система показывает выбор браузера, если он не назначен по умолчанию.
        CustomTabsIntent tabs = new CustomTabsIntent.Builder().build();
        String browser = browserPackage(context, uri);
        if (browser != null) tabs.intent.setPackage(browser);
        tabs.launchUrl(context, uri);
    };

    /** Браузер, которому отдаём внешнюю ссылку: системный по умолчанию, иначе известный, иначе вкладки Custom Tabs. */
    static String browserPackage(Context context, Uri uri) {
        android.content.pm.PackageManager manager = context.getPackageManager();
        try {
            android.content.pm.ResolveInfo resolved = manager.resolveActivity(
                    new android.content.Intent(android.content.Intent.ACTION_VIEW, uri)
                            .addCategory(android.content.Intent.CATEGORY_BROWSABLE),
                    android.content.pm.PackageManager.MATCH_DEFAULT_ONLY);
            if (resolved != null && resolved.activityInfo != null && resolved.activityInfo.packageName != null
                    && !"android".equals(resolved.activityInfo.packageName)) return resolved.activityInfo.packageName;
        } catch (RuntimeException ignored) {
            // Некоторые прошивки отвечают ошибкой на запрос без кандидатов.
        }
        for (String known : new String[]{"com.android.chrome", "com.sec.android.app.sbrowser", "org.mozilla.firefox",
                "com.brave.browser", "com.microsoft.emmx", "com.yandex.browser", "com.opera.browser",
                "org.vivaldi.browser", "com.opera.mini.native"}) {
            try {
                manager.getPackageInfo(known, 0);
                return known;
            } catch (android.content.pm.PackageManager.NameNotFoundException ignored) {
                // Браузер не установлен.
            }
        }
        return androidx.browser.customtabs.CustomTabsClient.getPackageName(context, null);
    }

    /** @return хэштег без решётки, если ссылка ведёт на поиск записей VK, иначе null. */
    private static String hashtagOf(Uri uri, String query) {
        String path = uri.getPath() == null ? "" : uri.getPath();
        if (!"/search".equalsIgnoreCase(path)) return null;
        String value = queryParam(query, TAG_QUERY);
        if (value == null) return null;
        // Решётка в запросе бывает закодирована (%23tag), а бывает опущена (tag).
        String decoded = Uri.decode(value).trim();
        String tag = decoded.startsWith("#") ? decoded.substring(1) : decoded;
        return tag.length() > 0 && !tag.contains(" ") ? tag : null;
    }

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
