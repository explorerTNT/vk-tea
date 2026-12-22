package com.vktea.notifications;

import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.Locale;

import okhttp3.HttpUrl;

/** Recognises only VK web links; unsupported destinations remain available in the in-app web view. */
final class NotificationTarget {
    enum Kind { POST, PHOTO, VIDEO, PROFILE, WEB }

    private static final Pattern OBJECT = Pattern.compile("^(wall|photo|video)(-?[0-9]+)_([0-9]+)(?:_([A-Za-z0-9_-]+))?(?:/.*)?$");
    private static final Pattern PROFILE = Pattern.compile("^(id|club|public|event)([0-9]+)$");
    private static final Pattern ACCESS_KEY = Pattern.compile("^[A-Za-z0-9_-]{1,256}$");
    final Kind kind;
    final long ownerId, itemId, commentId;
    final String accessKey;
    final HttpUrl url;

    private NotificationTarget(Kind kind, long ownerId, long itemId, String accessKey, HttpUrl url) {
        this(kind, ownerId, itemId, accessKey, url, 0);
    }

    private NotificationTarget(Kind kind, long ownerId, long itemId, String accessKey, HttpUrl url, long commentId) {
        this.kind = kind; this.ownerId = ownerId; this.itemId = itemId; this.commentId = commentId;
        this.accessKey = accessKey == null ? "" : accessKey; this.url = url;
    }

    static HttpUrl safeUrl(String raw) {
        HttpUrl url = raw == null ? null : HttpUrl.parse(raw);
        if (url == null || !url.isHttps() || url.port() != 443
                || !url.username().isEmpty() || !url.password().isEmpty()) return null;
        String host = url.host();
        return host.equals("vk.com") || host.equals("vk.ru") || host.equals("m.vk.com")
                || host.equals("m.vk.ru") || host.equals("www.vk.com") || host.equals("www.vk.ru") ? url : null;
    }

    static NotificationTarget parse(String raw) {
        HttpUrl url = safeUrl(raw);
        if (url == null) return null;
        // Only a single, numeric wall reply is understood natively. Preserve every other
        // context in the web fallback instead of guessing its meaning.
        NotificationTarget replyTarget = wallReply(url);
        if (replyTarget != null) return replyTarget;
        // Native screens currently cannot preserve a target comment, fragment, or ambiguous
        // query key. Keep those links intact in the embedded WebView instead of dropping context.
        if (hasWebOnlyContext(url)) return web(url);
        // VK may put the selected object inside z or w on a feed/profile page.
        NotificationTarget target = object(url.queryParameter("z"), url);
        if (target == null) target = object(url.queryParameter("w"), url);
        if (target == null && url.pathSize() == 1) target = object(url.pathSegments().get(0), url);
        if (target != null) {
            // wall.getById does not document how a web access key maps to its hash parameter.
            return target.kind == Kind.POST && !target.accessKey.isEmpty() ? web(url) : target;
        }
        if (url.pathSize() == 1) {
            Matcher profile = PROFILE.matcher(url.pathSegments().get(0));
            if (profile.matches()) try {
                long id = Long.parseLong(profile.group(2));
                if (id > 0) return new NotificationTarget(Kind.PROFILE,
                        "id".equals(profile.group(1)) ? id : -id, 0, "", url);
            } catch (NumberFormatException ignored) { }
        }
        return web(url);
    }

    private static NotificationTarget wallReply(HttpUrl original) {
        HttpUrl url = original;
        if (url.queryParameterNames().size() == 1 && (url.queryParameter("w") != null || url.queryParameter("z") != null)) {
            String nested = url.queryParameter("w") != null ? url.queryParameter("w") : url.queryParameter("z");
            url = HttpUrl.parse("https://vk.com/" + (nested.startsWith("/") ? nested.substring(1) : nested));
            if (url == null || !"vk.com".equals(url.host())) return null;
        }
        if (url.fragment() != null || (url.pathSize() != 1 && !(url.pathSize() == 2 && "all".equals(url.pathSegments().get(1)))) || url.queryParameterNames().size() != 1
                || url.queryParameterValues("reply").size() != 1) return null;
        String reply = url.queryParameter("reply");
        if (reply == null || !reply.matches("[1-9][0-9]{0,18}")) return null;
        NotificationTarget post = object(url.pathSegments().get(0), original);
        if (post == null || post.kind != Kind.POST || !post.accessKey.isEmpty()) return null;
        try {
            long comment = Long.parseLong(reply);
            return new NotificationTarget(Kind.POST, post.ownerId, post.itemId, "", original, comment);
        } catch (NumberFormatException ignored) { return null; }
    }

    static String safeAccessKey(String value) {
        return value != null && ACCESS_KEY.matcher(value).matches() ? value : "";
    }

    private static NotificationTarget web(HttpUrl url) {
        return new NotificationTarget(Kind.WEB, 0, 0, "", url);
    }

    private static boolean hasWebOnlyContext(HttpUrl url) {
        if (url.fragment() != null && !url.fragment().isEmpty()) return true;
        for (String name : url.queryParameterNames()) {
            String lower = name.toLowerCase(Locale.ROOT);
            if (lower.equals("access_key") || lower.equals("hash") || lower.equals("reply")
                    || lower.equals("comment") || lower.equals("comment_id") || lower.equals("thread")
                    || lower.equals("thread_id") || lower.equals("reply_to") || lower.equals("reply_to_comment")) return true;
            if (lower.equals("w") || lower.equals("z")) {
                for (String value : url.queryParameterValues(name))
                    if (value != null && (value.contains("?") || value.contains("#") || value.contains("&"))) return true;
            }
        }
        return false;
    }

    private static NotificationTarget object(String value, HttpUrl url) {
        if (value == null) return null;
        Matcher match = OBJECT.matcher(value.startsWith("/") ? value.substring(1) : value);
        if (!match.matches()) return null;
        try {
            long owner = Long.parseLong(match.group(2)), id = Long.parseLong(match.group(3));
            if (owner == 0 || owner == Long.MIN_VALUE || id <= 0) return null;
            if (match.group(4) != null && safeAccessKey(match.group(4)).isEmpty()) return null;
            Kind kind = "wall".equals(match.group(1)) ? Kind.POST :
                    "photo".equals(match.group(1)) ? Kind.PHOTO : Kind.VIDEO;
            return new NotificationTarget(kind, owner, id, match.group(4), url);
        } catch (NumberFormatException ignored) { return null; }
    }
}
