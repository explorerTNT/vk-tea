package com.vktea.share;

import android.content.Context;
import android.os.Handler;
import android.os.Looper;

import com.vktea.api.VKApi;
import com.vktea.auth.Session;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.File;
import java.io.FileInputStream;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.TimeUnit;

import okhttp3.Call;
import okhttp3.FormBody;
import okhttp3.HttpUrl;
import okhttp3.MediaType;
import okhttp3.MultipartBody;
import okhttp3.OkHttpClient;
import okhttp3.Request;
import okhttp3.RequestBody;
import okhttp3.Response;

/** One explicitly confirmed share; files remain owned and cleaned up by the caller. */
public final class ExternalShareSender implements AutoCloseable {
    public enum Destination { OWN_WALL, COMMUNITY, DIALOG }
    public enum Result { SUCCESS, FAILED, UNKNOWN, SESSION_CHANGED }
    public interface Callback { void onResult(Result result); }

    private static final long MAX_PHOTO_BYTES = 20L * 1024 * 1024;
    private static final int MAX_PHOTOS = 10;
    private final Context context;
    private final Handler main = new Handler(Looper.getMainLooper());
    private final OkHttpClient client;
    private final HttpUrl endpoint;
    private final Sessions sessions;
    private boolean closed;
    private boolean busy;
    private Call activeCall;

    public ExternalShareSender(Context context) {
        this(context, new OkHttpClient(), HttpUrl.get("https://api.vk.com/"), () -> {
            Session.Snapshot value = Session.snapshot(context.getApplicationContext());
            return new Credentials(value.token, value.secret, value.userId, value.generation);
        });
    }

    interface Sessions { Credentials get(); }
    static final class Credentials {
        final String token, secret, userId;
        final long generation;
        Credentials(String token, String secret, String userId, long generation) {
            this.token = token; this.secret = secret; this.userId = userId; this.generation = generation;
        }
    }
    ExternalShareSender(Context context, OkHttpClient base, HttpUrl endpoint, Sessions sessions) {
        this.context = context.getApplicationContext();
        this.endpoint = endpoint;
        this.sessions = sessions;
        client = base.newBuilder().retryOnConnectionFailure(false)
                .followRedirects(false).followSslRedirects(false)
                .connectTimeout(15, TimeUnit.SECONDS).readTimeout(30, TimeUnit.SECONDS)
                .callTimeout(120, TimeUnit.SECONDS).addNetworkInterceptor(chain -> {
                    Response response = chain.proceed(chain.request());
                    return response.code() == 503
                            ? response.newBuilder().header("Retry-After", "2147483647").build() : response;
                }).build();
    }

    /** Returns false when inputs are invalid, a send is already running, or this sender is closed. */
    public synchronized boolean send(Destination destination, long targetId, String text,
                                     List<File> photos, Callback callback) {
        if (closed || busy || callback == null || destination == null || text == null || photos == null
                || photos.size() > MAX_PHOTOS || (text.trim().isEmpty() && photos.isEmpty())
                || (destination == Destination.OWN_WALL && targetId != 0)
                || (destination == Destination.COMMUNITY && targetId <= 0)
                || (destination == Destination.DIALOG && (targetId == 0 || targetId == Long.MIN_VALUE
                || targetId == 2_000_000_000L))) return false;
        final List<File> copy = new ArrayList<>(photos);
        for (File file : copy) if (!validPhoto(file)) return false;
        Credentials session = sessions.get();
        if (session == null || session.token == null || session.token.isEmpty() || session.userId == null || session.userId.isEmpty()) return false;
        busy = true;
        new Thread(() -> run(destination, targetId, text, copy, session, callback), "external-share").start();
        return true;
    }

    private boolean validPhoto(File file) {
        if (file == null) return false;
        try {
            File cache = context.getCacheDir().getCanonicalFile();
            File path = file.getCanonicalFile();
            return path.getPath().startsWith(cache.getPath() + File.separator)
                    && path.isFile() && path.length() > 0 && path.length() <= MAX_PHOTO_BYTES;
        } catch (Exception ignored) { return false; }
    }

    private void run(Destination destination, long targetId, String text, List<File> photos,
                     Credentials session, Callback callback) {
        Result result;
        boolean attempted = false;
        try {
            List<String> attachments = new ArrayList<>();
            for (File photo : photos) {
                if (!validPhoto(photo)) throw new IllegalStateException();
                attachments.add(upload(photo, destination, targetId, session));
            }
            check(session);
            LinkedHashMap<String, String> params = new LinkedHashMap<>();
            if (!text.isEmpty()) params.put("message", text);
            if (!attachments.isEmpty()) params.put("attachments", String.join(",", attachments));
            String method;
            if (destination == Destination.DIALOG) {
                method = "messages.send";
                params.put("peer_id", Long.toString(targetId));
                int randomId; do { randomId = new SecureRandom().nextInt(); } while (randomId == 0);
                params.put("random_id", Integer.toString(randomId));
                // messages.send uses singular "attachment" while wall.post uses "attachments".
                if (!attachments.isEmpty()) { params.remove("attachments"); params.put("attachment", String.join(",", attachments)); }
            } else {
                method = "wall.post";
                if (destination == Destination.COMMUNITY) params.put("owner_id", Long.toString(-targetId));
            }
            attempted = true;
            JSONObject response = api(method, params, session);
            JSONObject error = response.optJSONObject("error");
            if (response.has("error") && response.has("response")) result = Result.UNKNOWN;
            else if (error != null && error.optInt("error_code", 0) > 0) result = Result.FAILED;
            else if (response.has("error")) result = Result.UNKNOWN;
            else if (destination == Destination.DIALOG && response.optLong("response", 0) > 0) result = Result.SUCCESS;
            else if (destination != Destination.DIALOG && response.optJSONObject("response") != null
                    && response.optJSONObject("response").optLong("post_id", 0) > 0) result = Result.SUCCESS;
            else result = Result.UNKNOWN;
        } catch (SessionChanged ignored) {
            result = attempted ? Result.UNKNOWN : Result.SESSION_CHANGED;
        } catch (Exception ignored) {
            result = attempted ? Result.UNKNOWN : Result.FAILED;
        }
        Result finalResult = result;
        main.post(() -> {
            synchronized (ExternalShareSender.this) {
                busy = false;
                if (closed) return;
            }
            callback.onResult(finalResult);
        });
    }

    private String upload(File file, Destination destination, long targetId, Credentials session) throws Exception {
        boolean dialog = destination == Destination.DIALOG;
        LinkedHashMap<String, String> params = new LinkedHashMap<>();
        if (dialog) params.put("peer_id", Long.toString(targetId));
        else if (destination == Destination.COMMUNITY) params.put("group_id", Long.toString(targetId));
        JSONObject server = api(dialog ? "photos.getMessagesUploadServer" : "photos.getWallUploadServer", params, session)
                .optJSONObject("response");
        HttpUrl url = HttpUrl.parse(server == null ? "" : server.optString("upload_url", ""));
        if (!allowedUpload(url)) throw new IllegalStateException();
        String mime = imageMime(file);
        if (mime == null) throw new IllegalStateException();
        RequestBody body = new MultipartBody.Builder().setType(MultipartBody.FORM)
                .addFormDataPart("photo", mime.equals("image/png") ? "photo.png" : "photo.jpg",
                        RequestBody.create(file, MediaType.parse(mime))).build();
        JSONObject uploaded = execute(new Request.Builder().url(url).post(body).build(), session);
        String image = uploaded.optString("photo", ""), hash = uploaded.optString("hash", "");
        if (image.isEmpty() || hash.isEmpty() || !uploaded.has("server")) throw new IllegalStateException();
        params.clear();
        params.put("server", uploaded.optString("server")); params.put("photo", image); params.put("hash", hash);
        if (!dialog && destination == Destination.COMMUNITY) params.put("group_id", Long.toString(targetId));
        JSONArray saved = api(dialog ? "photos.saveMessagesPhoto" : "photos.saveWallPhoto", params, session)
                .optJSONArray("response");
        JSONObject item = saved == null ? null : saved.optJSONObject(0);
        long owner = item == null ? 0 : item.optLong("owner_id", 0), id = item == null ? 0 : item.optLong("id", 0);
        if (owner == 0 || id <= 0) throw new IllegalStateException();
        String key = item.optString("access_key", "");
        return "photo" + owner + "_" + id + (key.isEmpty() ? "" : "_" + key);
    }

    static boolean allowedUpload(HttpUrl url) {
        if (url == null || !url.isHttps() || url.port() != 443 || !url.username().isEmpty() || !url.password().isEmpty()) return false;
        String host = url.host();
        return host.equals("vk.com") || host.endsWith(".vk.com") || host.equals("vk.ru") || host.endsWith(".vk.ru")
                || host.equals("userapi.com") || host.endsWith(".userapi.com");
    }

    /** Accept only file signatures handled by VK's photo uploader, independent of the declared MIME. */
    static String imageMime(File file) {
        byte[] head = new byte[8];
        try (FileInputStream input = new FileInputStream(file)) {
            int count = 0, read;
            while (count < head.length && (read = input.read(head, count, head.length - count)) > 0) count += read;
            if (count >= 3 && (head[0] & 255) == 0xff && (head[1] & 255) == 0xd8 && (head[2] & 255) == 0xff)
                return "image/jpeg";
            if (count == 8 && (head[0] & 255) == 0x89 && head[1] == 0x50 && head[2] == 0x4e
                    && head[3] == 0x47 && head[4] == 0x0d && head[5] == 0x0a && head[6] == 0x1a && head[7] == 0x0a)
                return "image/png";
        } catch (Exception ignored) { }
        return null;
    }

    private JSONObject api(String method, LinkedHashMap<String, String> args, Credentials session) throws Exception {
        check(session);
        LinkedHashMap<String, String> fields = new LinkedHashMap<>();
        fields.put("v", "5.82"); fields.put("lang", Locale.getDefault().getLanguage());
        fields.put("https", "1"); fields.put("access_token", session.token); fields.putAll(args);
        if (session.secret != null && !session.secret.isEmpty()) fields.put("sig", signature(method, fields, session.secret));
        FormBody.Builder form = new FormBody.Builder();
        for (Map.Entry<String, String> field : fields.entrySet()) form.add(field.getKey(), field.getValue());
        return execute(new Request.Builder().url(endpoint.newBuilder().addPathSegments("method/" + method).build())
                .header("User-Agent", VKApi.userAgent()).post(form.build()).build(), session);
    }

    private JSONObject execute(Request request, Credentials session) throws Exception {
        check(session);
        Call call = client.newCall(request);
        synchronized (this) {
            if (closed) throw new IllegalStateException();
            activeCall = call;
        }
        try {
            check(session);
            try (Response response = call.execute()) {
                if (!response.isSuccessful() || response.body() == null
                        || response.body().source().request(65537) && response.body().source().buffer().size() > 65536)
                    throw new IllegalStateException();
                JSONObject result = new JSONObject(response.body().string());
                check(session);
                return result;
            }
        } finally {
            synchronized (this) { if (activeCall == call) activeCall = null; }
        }
    }

    private void check(Credentials original) throws Exception {
        synchronized (this) { if (closed) throw new IllegalStateException(); }
        Credentials current = sessions.get();
        if (current == null || current.generation != original.generation
                || !java.util.Objects.equals(current.token, original.token)
                || !java.util.Objects.equals(current.secret, original.secret)
                || !java.util.Objects.equals(current.userId, original.userId)) throw new SessionChanged();
    }

    private static final class SessionChanged extends Exception { }

    private static String signature(String method, LinkedHashMap<String, String> fields, String secret) throws Exception {
        StringBuilder source = new StringBuilder("/method/").append(method).append('?');
        for (Map.Entry<String, String> field : fields.entrySet()) {
            if (source.charAt(source.length() - 1) != '?') source.append('&');
            source.append(field.getKey()).append('=').append(field.getValue());
        }
        byte[] digest = MessageDigest.getInstance("MD5").digest(source.append(secret).toString().getBytes(StandardCharsets.UTF_8));
        StringBuilder result = new StringBuilder();
        for (byte value : digest) { result.append(Character.forDigit((value >>> 4) & 15, 16)); result.append(Character.forDigit(value & 15, 16)); }
        return result.toString();
    }

    @Override public synchronized void close() {
        closed = true;
        if (activeCall != null) activeCall.cancel();
    }
}
