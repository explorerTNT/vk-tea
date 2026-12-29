package com.vktea.api;

import android.content.Context;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;

import com.vktea.auth.Session;

import org.json.JSONObject;
import org.json.JSONException;

import java.io.File;
import java.io.IOException;
import java.security.MessageDigest;
import java.time.Clock;
import java.util.Locale;
import java.util.function.BooleanSupplier;

public class VKApi {

    public interface Callback {
        void success(JSONObject response);

        void error(Exception e);
    }

    /** The request belonged to a session that is no longer current. */
    public static final class SessionChangedException extends Exception {
        public SessionChangedException() { super("Session changed"); }
    }
    /** An optional request guard rejected the request before network dispatch. */
    public static final class RequestSuppressedException extends Exception {
        public RequestSuppressedException() { super("Request suppressed"); }
    }

    private static final String API_HOST = "api.vk.com";
    private static final String API_VERSION = "5.82";
    private static final String OFFICIAL_APP_VERSION = "8.185-55039";
    private static final Handler MAIN = new Handler(Looper.getMainLooper());
    /** Клиент чтения: подменяется только офлайн-тестами. */
    static okhttp3.OkHttpClient CLIENT = new okhttp3.OkHttpClient();
    private static final okhttp3.OkHttpClient MUTATION_CLIENT = mutationClient(CLIENT);
    /** Кеш ответов на чтение; создаётся лениво, тесты подменяют. */
    static volatile ApiCache CACHE;

    static okhttp3.OkHttpClient mutationClient(okhttp3.OkHttpClient source) {
        return source.newBuilder().retryOnConnectionFailure(false).followRedirects(false).followSslRedirects(false)
                // OkHttp may replay a 503 with Retry-After: 0 even if connection retries are disabled.
                .addNetworkInterceptor(chain -> {
                    okhttp3.Response response = chain.proceed(chain.request());
                    return response.code() == 503
                            ? response.newBuilder().header("Retry-After", "2147483647").build() : response;
                }).build();
    }

    public static String userAgent() {
        return String.format(Locale.US,
            "VKAndroidApp/%s (Android %s; SDK %d; %s; %s %s; %s)",
            OFFICIAL_APP_VERSION,
            Build.VERSION.RELEASE,
            Build.VERSION.SDK_INT,
            Build.SUPPORTED_ABIS.length > 0 ? Build.SUPPORTED_ABIS[0] : "arm64-v8a",
            Build.MANUFACTURER,
            Build.MODEL,
            Locale.getDefault().getLanguage());
    }

    public static void get(Context context, String method, String params, Callback callback) {
        get(context, method, params, callback, CLIENT);
    }

    /** Evaluate a thread-safe access guard immediately before a read request is dispatched. */
    public static void getGuarded(Context context, String method, String params, Callback callback,
                                  BooleanSupplier guard) {
        get(context, method, params, callback, MUTATION_CLIENT, null, guard);
    }

    /** @param version API-версия конкретного вызова (null = 5.82); например getHistory с reply_message - 5.92. */
    public static void get(Context context, String method, String params, Callback callback, String version) {
        get(context, method, params, callback, CLIENT, version);
    }

    /** One attempt only for user-confirmed account changes; no automatic redirects or connection retries. */
    public static void mutate(Context context, String method, String params, Callback callback) {
        get(context, method, params, callback, MUTATION_CLIENT, null);
    }

    public static void mutate(Context context, String method, String params, Callback callback, String version) {
        get(context, method, params, callback, MUTATION_CLIENT, version);
    }

    /** Guard is evaluated on the network thread immediately before dispatch, and must be thread-safe. */
    public static void mutateGuarded(Context context, String method, String params, Callback callback,
                                     BooleanSupplier guard) {
        get(context, method, params, callback, MUTATION_CLIENT, null, guard);
    }

    /** Package-private transport injection is used only by offline synthetic tests. */
    static void get(Context context, String method, String params, Callback callback,
                    okhttp3.OkHttpClient client) {
        get(context, method, params, callback, client, null);
    }

    static void get(Context context, String method, String params, Callback callback,
                    okhttp3.OkHttpClient client, String version) {
        get(context, method, params, callback, client, version, null);
    }

    static void get(Context context, String method, String params, Callback callback,
                    okhttp3.OkHttpClient client, String version, BooleanSupplier guard) {
        Session.Snapshot snapshot = Session.snapshot(context);
        if (snapshot.token == null || snapshot.token.isEmpty()) {
            dispatch(snapshot.generation, callback, null, new Exception("Authentication required"));
            return;
        }
        new Thread(() -> {
            try {
                if (snapshot.generation != Session.generation()) {
                    dispatch(snapshot.generation, callback, null, new SessionChangedException());
                    return;
                }
                // Кешируются только ответы на чтение, и только методов из списка в ApiCache.
                String account = snapshot.userId == null ? "" : snapshot.userId;
                ApiCache cache = null;
                long ttl = -1;
                if (client == CLIENT && guard == null) {
                    ttl = ApiCache.ttl(method);
                    if (ttl >= 0) {
                        cache = defaultCache(context);
                        String fresh = cache.get(method, params, account);
                        if (fresh != null) {
                            JSONObject cached = new JSONObject(fresh);
                            if (cached.has("response")) {
                                dispatch(snapshot.generation, callback, cached, null);
                                return;
                            }
                        }
                    }
                }
                String query = "v=" + (version == null ? API_VERSION : version)
                        + "&lang=" + Locale.getDefault().getLanguage()
                        + "&https=1"
                        + "&access_token=" + snapshot.token
                        + (params == null || params.isEmpty() ? "" : "&" + params);
                String url;
                if (snapshot.secret != null && !snapshot.secret.isEmpty()) {
                    String sigSource = "/method/" + method + "?" + query + snapshot.secret;
                    url = "https://" + API_HOST + "/method/" + method + "?" + query + "&sig=" + md5(sigSource);
                } else {
                    url = "https://" + API_HOST + "/method/" + method + "?" + query;
                }
                okhttp3.Request request = new okhttp3.Request.Builder()
                        .url(url)
                        .header("User-Agent", userAgent())
                        .build();
                if (snapshot.generation != Session.generation()) {
                    dispatch(snapshot.generation, callback, null, new SessionChangedException());
                    return;
                }
                if (guard != null) {
                    boolean permitted;
                    try { permitted = guard.getAsBoolean(); }
                    catch (RuntimeException ignored) { permitted = false; }
                    if (!permitted) {
                        dispatch(snapshot.generation, callback, null, new RequestSuppressedException());
                        return;
                    }
                }
                try (okhttp3.Response response = client.newCall(request).execute()) {
                    if (client == MUTATION_CLIENT && !response.isSuccessful()) {
                        throw new IOException("VK mutation returned an HTTP error");
                    }
                    String body = response.body() != null ? response.body().string() : "";
                    JSONObject root = new JSONObject(body);
                    if (root.has("response")) {
                        // Ответ не должен содержать ключи сессии; такой в кеш не попадает.
                        if (cache != null && (snapshot.token == null || !body.contains(snapshot.token)))
                            cache.put(method, params, account, body);
                        dispatch(snapshot.generation, callback, root, null);
                    } else {
                        // Responses may echo request parameters including credentials, so the text of a
                        // refusal is logged only when it does not mention the token.
                        JSONObject refused = root.optJSONObject("error");
                        int code = refused == null ? 0 : refused.optInt("error_code", 0);
                        String reason = refused == null ? "" : refused.optString("error_msg", "");
                        if (snapshot.token != null && reason.contains(snapshot.token)) reason = "";
                        android.util.Log.e("VKTea", "api error " + method + " code " + code + " " + reason);
                        com.vktea.util.AppLog.log("api", method + ": api error " + code);
                        dispatch(snapshot.generation, callback, null, new Exception("VK API error"));
                    }
                }
            } catch (Exception e) {
                // Transport exception text can include the complete authenticated URL.
                android.util.Log.e("VKTea", "api fail " + method);
                com.vktea.util.AppLog.log("api", method + " fail: " + e.getClass().getSimpleName());
                dispatch(snapshot.generation, callback, null, safeFailure(e));
            }
        }).start();
    }

    private static ApiCache defaultCache(Context context) {
        ApiCache cache = CACHE;
        if (cache == null) {
            synchronized (VKApi.class) {
                cache = CACHE;
                if (cache == null) {
                    File dir = new File(context.getApplicationContext().getCacheDir(), "api_cache");
                    cache = ApiCache.open(dir, Clock.systemUTC());
                    CACHE = cache;
                }
            }
        }
        return cache;
    }

    /** Удаляет кешированные ответы на чтение (выход из аккаунта, очистка кеша в настройках). */
    public static void clearCache(Context context) {
        File dir = new File(context.getApplicationContext().getCacheDir(), "api_cache");
        new Thread(() -> {
            ApiCache cache = CACHE;
            if (cache != null) cache.clear();
            File[] files = dir.listFiles();
            if (files != null) for (File file : files) file.delete();
        }, "api-cache-clear").start();
    }

    private static Exception safeFailure(Exception error) {
        // Preserve the category used by LongPoll's bounded retry, never transport details.
        if (error instanceof IOException) return new IOException("Network request failed");
        if (error instanceof JSONException) return new JSONException("Invalid VK response");
        return new Exception("VK request failed");
    }

    private static void dispatch(long generation, Callback callback, JSONObject response, Exception error) {
        MAIN.post(() -> {
            if (generation != Session.generation()) callback.error(new SessionChangedException());
            else if (error != null) callback.error(error);
            else callback.success(response);
        });
    }

    private static String md5(String s) throws Exception {
        MessageDigest digest = MessageDigest.getInstance("MD5");
        byte[] hash = digest.digest(s.getBytes("UTF-8"));
        StringBuilder sb = new StringBuilder();
        for (byte b : hash) {
            sb.append(String.format("%02x", b));
        }
        return sb.toString();
    }
}
