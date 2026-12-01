package com.vktea.msg;

import com.vktea.api.VKApi;
import com.vktea.auth.Session;

import org.json.JSONObject;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.TimeUnit;

import okhttp3.Call;
import okhttp3.Callback;
import okhttp3.HttpUrl;
import okhttp3.OkHttpClient;
import okhttp3.Request;
import okhttp3.Response;

/** One cancellable, nonlogging read; no retry or redirects and no private data in errors. */
final class MessageNotificationTransport {
    interface Result { void success(JSONObject root); void failure(); }
    private final OkHttpClient client;
    private final HttpUrl endpoint;

    MessageNotificationTransport() {
        this(new OkHttpClient(), HttpUrl.get("https://api.vk.com/"));
    }
    MessageNotificationTransport(OkHttpClient source, HttpUrl endpoint) {
        this.endpoint = endpoint;
        client = source.newBuilder().retryOnConnectionFailure(false).followRedirects(false).followSslRedirects(false)
                .addNetworkInterceptor(chain -> {
                    Response response = chain.proceed(chain.request());
                    return response.code() == 503
                            ? response.newBuilder().header("Retry-After", "2147483647").build() : response;
                })
                .connectTimeout(15, TimeUnit.SECONDS).readTimeout(20, TimeUnit.SECONDS)
                .callTimeout(30, TimeUnit.SECONDS).build();
    }
    Call fetch(Session.Snapshot session, Result callback) {
        LinkedHashMap<String, String> fields = new LinkedHashMap<>();
        fields.put("v", "5.82"); fields.put("lang", Locale.getDefault().getLanguage());
        fields.put("https", "1"); fields.put("access_token", session.token);
        fields.put("count", "100"); fields.put("extended", "0");
        if (session.secret != null && !session.secret.isEmpty()) fields.put("sig", signature(fields, session.secret));
        HttpUrl.Builder url = endpoint.newBuilder().addPathSegments("method/messages.getConversations");
        for (Map.Entry<String, String> field : fields.entrySet()) url.addQueryParameter(field.getKey(), field.getValue());
        Call call = client.newCall(new Request.Builder().url(url.build()).header("User-Agent", VKApi.userAgent()).get().build());
        call.enqueue(new Callback() {
            @Override public void onFailure(Call ignored, IOException error) { callback.failure(); }
            @Override public void onResponse(Call ignored, Response response) {
                try (Response received = response) {
                    if (!received.isSuccessful() || received.body() == null
                            || received.body().source().request(2 * 1024 * 1024 + 1L)
                            && received.body().source().buffer().size() > 2 * 1024 * 1024) {
                        callback.failure(); return;
                    }
                    JSONObject root = new JSONObject(received.body().string());
                    if (root.optJSONObject("response") == null) callback.failure();
                    else callback.success(root);
                } catch (Exception error) { callback.failure(); }
            }
        });
        return call;
    }
    private static String signature(LinkedHashMap<String, String> fields, String secret) {
        StringBuilder source = new StringBuilder("/method/messages.getConversations?");
        for (Map.Entry<String, String> field : fields.entrySet()) {
            if (source.charAt(source.length() - 1) != '?') source.append('&');
            source.append(field.getKey()).append('=').append(field.getValue());
        }
        try {
            byte[] digest = MessageDigest.getInstance("MD5").digest(source.append(secret).toString().getBytes(StandardCharsets.UTF_8));
            StringBuilder result = new StringBuilder();
            for (byte value : digest) { result.append(Character.forDigit((value >>> 4) & 15, 16)); result.append(Character.forDigit(value & 15, 16)); }
            return result.toString();
        } catch (Exception impossible) { throw new IllegalStateException("Signature unavailable"); }
    }
}
