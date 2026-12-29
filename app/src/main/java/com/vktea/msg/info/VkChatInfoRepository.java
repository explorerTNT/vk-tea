package com.vktea.msg.info;

import android.content.Context;
import android.os.Handler;
import android.os.Looper;

import com.vktea.api.VKApi;
import com.vktea.auth.Session;
import com.vktea.msg.ChatMessage;
import com.vktea.msg.info.ChatInfoError.Hint;
import com.vktea.msg.info.ChatInfoError.Kind;
import com.vktea.msg.info.ChatInfoModels.ChatInfo;
import com.vktea.msg.info.ChatInfoModels.Material;
import com.vktea.msg.info.ChatInfoModels.Members;
import com.vktea.msg.info.ChatInfoModels.Page;

import org.json.JSONException;
import org.json.JSONObject;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.TimeUnit;

import okhttp3.Call;
import okhttp3.FormBody;
import okhttp3.HttpUrl;
import okhttp3.OkHttpClient;
import okhttp3.Protocol;
import okhttp3.Request;
import okhttp3.Response;
import okhttp3.ResponseBody;

/** VK-транспорт экрана беседы: чтение GET-ом, изменения одним POST-ом без повторов. */
final class VkChatInfoRepository implements ChatInfoRepository {
    static final int MEMBERS_PAGE = 1000;
    static final int MATERIAL_PAGE = 50;
    static final int SEARCH_PAGE = 20;
    private static final long CHAT_OFFSET = 2_000_000_000L;
    private static final long MAX_RESPONSE_BYTES = 4 * 1024 * 1024;
    private static final String VERSION = "5.131";
    /** Список участников беседы: extended, count и offset появились в API позже базовой версии. */
    private static final String MEMBERS_API = "5.154";
    private static final String FIELDS = "first_name,last_name,sex,online,photo_50,photo_100";

    interface Sessions { Snapshot get(); }

    static final class Snapshot {
        final String token, secret, user;
        Snapshot(String token, String secret, String user) {
            this.token = token == null ? "" : token;
            this.secret = secret == null ? "" : secret;
            this.user = user == null ? "" : user;
        }
        boolean matches(Snapshot other) {
            return other != null && token.equals(other.token) && secret.equals(other.secret)
                    && user.equals(other.user);
        }
    }

    interface Parse<T> { T parse(JSONObject root) throws JSONException; }

    private final OkHttpClient client;
    private final HttpUrl endpoint;
    private final Sessions sessions;
    private final Handler main = new Handler(Looper.getMainLooper());
    private final Set<Call> calls = ConcurrentHashMap.newKeySet();
    private volatile boolean closed;

    VkChatInfoRepository(Context context) {
        this(new OkHttpClient(), HttpUrl.get("https://api.vk.com/"), () -> {
            Session.Snapshot current = Session.snapshot(context);
            return new Snapshot(current.token, current.secret, current.userId);
        });
    }

    /** Production fixes the destination above; the package-local transport seam keeps tests offline. */
    VkChatInfoRepository(OkHttpClient original, HttpUrl endpoint, Sessions sessions) {
        this.endpoint = endpoint;
        this.sessions = sessions;
        client = original.newBuilder().protocols(Collections.singletonList(Protocol.HTTP_1_1))
                .retryOnConnectionFailure(false).followRedirects(false).followSslRedirects(false)
                .connectTimeout(15, TimeUnit.SECONDS).readTimeout(20, TimeUnit.SECONDS).callTimeout(30, TimeUnit.SECONDS)
                .addNetworkInterceptor(chain -> {
                    Response response = chain.proceed(chain.request());
                    return response.code() == 503 ? response.newBuilder().header("Retry-After", "2147483647").build()
                            : response;
                }).build();
    }

    @Override public void info(long peerId, Callback<ChatInfo> callback) {
        LinkedHashMap<String, String> args = new LinkedHashMap<>();
        args.put("peer_ids", Long.toString(peerId));
        args.put("extended", "1");
        args.put("fields", FIELDS);
        get("messages.getConversationsById", args, root -> ChatInfoParser.info(root, peerId), callback);
    }

    @Override public void members(long peerId, Callback<Members> callback) {
        loadMembers(peerId, 0, 1, null, callback);
    }

    /** Больше стольких страниц участников за один показ не читаем: список обрезается и помечается. */
    private static final int MAX_MEMBER_PAGES = 10;

    private void loadMembers(long peerId, int offset, int page, Members base, Callback<Members> callback) {
        LinkedHashMap<String, String> args = new LinkedHashMap<>();
        args.put("peer_id", Long.toString(peerId));
        args.put("extended", "1");
        args.put("fields", FIELDS);
        args.put("count", Integer.toString(MEMBERS_PAGE));
        args.put("offset", Integer.toString(offset));
        // В 5.131 этот метод не знает ни extended (с 5.144), ни count и offset (с 5.154), поэтому
        // список участников читается более новой версией API, как делает официальное приложение.
        get("messages.getConversationMembers", args, MEMBERS_API, ChatInfoParser::members, new Callback<Members>() {
            @Override public void success(Members next) {
                if (closed) return;
                Members merged = ChatInfoParser.merge(base, next);
                boolean more = !next.items.isEmpty() && merged.items.size() < merged.count
                        && page < MAX_MEMBER_PAGES;
                if (more) loadMembers(peerId, offset + next.items.size(), page + 1, merged, callback);
                else callback.success(ordered(merged, sessions.get()));
            }
            @Override public void error(ChatInfoError error) { callback.error(error); }
        });
    }

    /** Список читается целиком: без создателя и администраторов в начале он не показывается. */
    private static Members ordered(Members merged, Snapshot session) {
        boolean truncated = merged.items.size() < merged.count;
        long me = 0;
        try { me = Long.parseLong(session.user); } catch (NumberFormatException | NullPointerException ignored) { me = 0; }
        Members marked = truncated ? merged : ChatInfoParser.withOwner(merged, me);
        Members result = ChatInfoParser.ordered(marked);
        return truncated ? new Members(result.items, result.people, result.count, true) : result;
    }

    @Override public void invite(long peerId, long userId, Callback<Boolean> callback) {
        LinkedHashMap<String, String> args = chat(peerId);
        args.put("user_id", Long.toString(userId));
        post("messages.addChatUser", args, callback);
    }

    @Override public void remove(long peerId, long memberId, Callback<Boolean> callback) {
        LinkedHashMap<String, String> args = chat(peerId);
        args.put("member_id", Long.toString(memberId));
        post("messages.removeChatUser", args, callback);
    }

    @Override public void setAdmin(long peerId, long userId, boolean admin, Callback<Boolean> callback) {
        LinkedHashMap<String, String> args = chat(peerId);
        args.put("user_id", Long.toString(userId));
        args.put("is_admin", admin ? "1" : "0");
        post("messages.setAdmin", args, callback);
    }

    @Override public void rename(long peerId, String title, Callback<Boolean> callback) {
        LinkedHashMap<String, String> args = chat(peerId);
        args.put("title", title);
        post("messages.editChat", args, callback);
    }

    @Override public void mute(long peerId, boolean sound, long untilEpochSeconds, Callback<Boolean> callback) {
        LinkedHashMap<String, String> args = new LinkedHashMap<>();
        args.put("peer_id", Long.toString(peerId));
        args.put("time", Long.toString(untilEpochSeconds));
        args.put("sound", sound ? "1" : "0");
        post("account.setSilenceMode", args, callback);
    }

    /** messages.* для бесед принимают chat_id - номер без префикса 2000000000. */
    private static LinkedHashMap<String, String> chat(long peerId) {
        LinkedHashMap<String, String> args = new LinkedHashMap<>();
        args.put("chat_id", Long.toString(peerId - CHAT_OFFSET));
        return args;
    }

    @Override public void materials(long peerId, String type, String startFrom, Callback<Page<Material>> callback) {
        String cursor = startFrom == null ? "" : startFrom;
        if (!ChatInfoModels.LINK.equals(type)) {
            get("messages.getHistoryAttachments", materialArgs(peerId, type, cursor),
                    root -> ChatInfoParser.materials(root, type), callback);
            return;
        }
        String[] cursors = cursor.split("\\|", -1);
        loadLinks(peerId, cursors.length > 0 ? cursors[0] : "", cursors.length > 1 ? cursors[1] : "", callback);
    }

    private static LinkedHashMap<String, String> materialArgs(long peerId, String media, String startFrom) {
        LinkedHashMap<String, String> args = new LinkedHashMap<>();
        args.put("peer_id", Long.toString(peerId));
        args.put("media_type", media);
        args.put("count", Integer.toString(MATERIAL_PAGE));
        args.put("photo_sizes", "1");
        if (!startFrom.isEmpty()) args.put("start_from", startFrom);
        return args;
    }

    /** Ссылки бывают внешние (share) и на страницы VK (link): VK отдаёт их двумя списками. */
    private void loadLinks(long peerId, String shareCursor, String linkCursor, Callback<Page<Material>> callback) {
        get("messages.getHistoryAttachments", materialArgs(peerId, "share", shareCursor),
                root -> ChatInfoParser.materials(root, ChatInfoModels.LINK), new Callback<Page<Material>>() {
            @Override public void success(Page<Material> shares) {
                if (!closed) pageLinks(peerId, linkCursor, shares, null, callback);
            }
            @Override public void error(ChatInfoError error) {
                // Один из двух списков VK может не отдать: второй всё равно показываем.
                ChatInfoError soft = recoverable(error) ? error : null;
                if (soft == null) callback.error(error);
                else if (!closed) pageLinks(peerId, linkCursor, Page.empty(), soft, callback);
            }
        });
    }

    private void pageLinks(long peerId, String linkCursor, Page<Material> shares, ChatInfoError sharesError,
                           Callback<Page<Material>> callback) {
        get("messages.getHistoryAttachments", materialArgs(peerId, "link", linkCursor),
                root -> ChatInfoParser.materials(root, ChatInfoModels.LINK), new Callback<Page<Material>>() {
            @Override public void success(Page<Material> links) {
                List<Material> items = new ArrayList<>(shares.items);
                Set<String> seen = new HashSet<>();
                for (Material item : shares.items) seen.add(item.messageId + "/" + item.url);
                for (Material item : links.items) {
                    if (seen.add(item.messageId + "/" + item.url)) items.add(item);
                }
                callback.success(new Page<>(items, -1, shares.nextFrom + "|" + links.nextFrom,
                        shares.hasMore || links.hasMore));
            }
            @Override public void error(ChatInfoError error) {
                // Отказ обоих списков - настоящая ошибка, а не пустая папка.
                if (!recoverable(error)) callback.error(error);
                else if (sharesError != null) callback.error(sharesError);
                else callback.success(new Page<>(shares.items, -1, shares.nextFrom + "|", shares.hasMore));
            }
        });
    }

    /** Сбой, который не мешает показать второй список ссылок. */
    private static boolean recoverable(ChatInfoError error) {
        return error.kind == Kind.API || error.kind == Kind.ACCESS || error.kind == Kind.MALFORMED;
    }

    @Override public void search(long peerId, String query, int offset, Callback<Page<ChatMessage>> callback) {
        String text = query == null ? "" : query.trim();
        if (text.isEmpty()) {
            main.post(() -> callback.success(Page.empty()));
            return;
        }
        LinkedHashMap<String, String> args = new LinkedHashMap<>();
        args.put("peer_id", Long.toString(peerId));
        args.put("q", text);
        args.put("count", Integer.toString(SEARCH_PAGE));
        args.put("offset", Integer.toString(Math.max(0, offset)));
        args.put("extended", "1");
        args.put("fields", FIELDS);
        args.put("photo_sizes", "1");
        get("messages.search", args, root -> ChatInfoParser.search(root, peerId, Math.max(0, offset)), callback);
    }

    @Override public void close() {
        closed = true;
        for (Call call : calls) call.cancel();
        calls.clear();
    }

    private <T> void get(String method, LinkedHashMap<String, String> args, Parse<T> parse, Callback<T> callback) {
        send(false, method, args, VERSION, parse, callback);
    }

    /** Чтение другой версией API: отдельные методы появились или изменились позже 5.131. */
    private <T> void get(String method, LinkedHashMap<String, String> args, String version, Parse<T> parse,
                         Callback<T> callback) {
        send(false, method, args, version, parse, callback);
    }

    private void post(String method, LinkedHashMap<String, String> args, Callback<Boolean> callback) {
        send(true, method, args, VERSION, root -> Boolean.TRUE, callback);
    }

    private <T> void send(boolean post, String method, LinkedHashMap<String, String> args, String version,
                          Parse<T> parse, Callback<T> callback) {
        Snapshot current = sessions.get();
        Snapshot session = current == null ? new Snapshot("", "", "") : current;
        if (session.token.isEmpty()) {
            main.post(() -> callback.error(new ChatInfoError(Kind.AUTH)));
            return;
        }
        LinkedHashMap<String, String> params = new LinkedHashMap<>();
        params.put("v", version);
        params.put("lang", Locale.getDefault().getLanguage());
        params.put("https", "1");
        params.put("access_token", session.token);
        params.putAll(args);
        if (!session.secret.isEmpty()) params.put("sig", signature(method, params, session.secret));
        HttpUrl.Builder url = endpoint.newBuilder().addPathSegments("method/" + method);
        Request.Builder request = new Request.Builder().header("User-Agent", VKApi.userAgent());
        if (post) {
            FormBody.Builder form = new FormBody.Builder();
            for (Map.Entry<String, String> entry : params.entrySet()) form.add(entry.getKey(), entry.getValue());
            request.url(url.build()).post(form.build());
        } else {
            for (Map.Entry<String, String> entry : params.entrySet())
                url.addQueryParameter(entry.getKey(), entry.getValue());
            request.url(url.build());
        }
        Call call = client.newCall(request.build());
        calls.add(call);
        if (closed) { call.cancel(); return; }
        call.enqueue(new okhttp3.Callback() {
            @Override public void onFailure(Call failed, IOException ignored) {
                finish(failed, session, callback, null, new ChatInfoError(Kind.NETWORK));
            }

            @Override public void onResponse(Call completed, Response response) {
                T value = null;
                ChatInfoError error = null;
                try (Response received = response) {
                    if (!received.isSuccessful()) error = httpError(received.code());
                    else {
                        ResponseBody body = received.body();
                        if (body == null || body.source().request(MAX_RESPONSE_BYTES + 1)
                                && body.source().buffer().size() > MAX_RESPONSE_BYTES) {
                            error = new ChatInfoError(Kind.MALFORMED);
                        } else {
                            JSONObject root = new JSONObject(body.string());
                            if (root.has("response")) {
                                Object raw = root.opt("response");
                                // Изменение, на которое VK ответил нулём, не считается выполненным.
                                if (post && refused(raw)) error = new ChatInfoError(Kind.API);
                                else value = parse.parse(root);
                            } else {
                                JSONObject refused = root.optJSONObject("error");
                                int code = refused == null ? 0 : refused.optInt("error_code", 0);
                                String message = refused == null ? "" : refused.optString("error_msg", "");
                                // Код и текст отказа уходят в журнал: по ним видно, какой запрос VK не принял.
                                android.util.Log.e("VKTea", "api error " + method + " code " + code + " " + message);
                                com.vktea.util.AppLog.log("api", method + ": refused " + code);
                                error = apiError(code, message);
                            }
                        }
                    }
                } catch (IOException ignored) {
                    error = new ChatInfoError(Kind.NETWORK);
                } catch (JSONException | RuntimeException ignored) {
                    error = new ChatInfoError(Kind.MALFORMED);
                }
                finish(completed, session, callback, value, error);
            }
        });
    }

    private static boolean refused(Object raw) {
        return Boolean.FALSE.equals(raw) || raw instanceof Number && ((Number) raw).intValue() == 0;
    }

    private <T> void finish(Call call, Snapshot session, Callback<T> callback, T value, ChatInfoError error) {
        main.post(() -> {
            calls.remove(call);
            if (closed || call.isCanceled()) return;
            // Ответ пришёл из другой сессии: не показываем его в новой.
            if (!session.matches(sessions.get())) callback.error(new ChatInfoError(Kind.AUTH));
            else if (error != null) callback.error(error);
            else callback.success(value);
        });
    }

    private static ChatInfoError httpError(int status) {
        Kind kind = status == 429 ? Kind.RATE_LIMITED : status == 401 ? Kind.AUTH
                : status == 403 ? Kind.ACCESS : Kind.HTTP;
        return new ChatInfoError(kind, 0, status);
    }

    private static ChatInfoError apiError(int code, String message) {
        Kind kind;
        switch (code) {
            case 5: case 17: case 25: case 28: kind = Kind.AUTH; break;
            case 7: case 14: case 15: case 20: case 23: case 200: case 201: case 203:
            case 902: case 904: case 942: case 944: case 945: case 946: kind = Kind.ACCESS; break;
            case 6: case 9: case 29: case 1105: kind = Kind.RATE_LIMITED; break;
            default: kind = Kind.API;
        }
        // Текст ошибки не сохраняется: оставляем только известные формулировки про приглашение.
        String lower = message == null ? "" : message.toLowerCase(Locale.ROOT);
        Hint hint = lower.contains("already in") ? Hint.ALREADY_IN
                : lower.contains("already left") ? Hint.ALREADY_LEFT : Hint.NONE;
        return new ChatInfoError(kind, code, 0, hint);
    }

    private static String signature(String method, LinkedHashMap<String, String> params, String secret) {
        StringBuilder raw = new StringBuilder("/method/").append(method).append('?');
        for (Map.Entry<String, String> field : params.entrySet()) {
            if (raw.charAt(raw.length() - 1) != '?') raw.append('&');
            raw.append(field.getKey()).append('=').append(field.getValue());
        }
        raw.append(secret);
        try {
            StringBuilder result = new StringBuilder(32);
            char[] hex = "0123456789abcdef".toCharArray();
            for (byte value : MessageDigest.getInstance("MD5").digest(raw.toString().getBytes(StandardCharsets.UTF_8)))
                result.append(hex[(value >>> 4) & 15]).append(hex[value & 15]);
            return result.toString();
        } catch (NoSuchAlgorithmException impossible) { throw new AssertionError("MD5 unavailable"); }
    }
}
