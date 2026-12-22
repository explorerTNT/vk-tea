package com.vktea.photos;

import android.content.Context;
import android.content.SharedPreferences;
import android.net.Uri;
import android.os.Handler;
import android.os.Looper;

import com.vktea.api.VKApi;
import com.vktea.auth.Session;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.security.MessageDigest;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.TimeUnit;
import java.util.function.BooleanSupplier;

import okhttp3.FormBody;
import okhttp3.HttpUrl;
import okhttp3.MediaType;
import okhttp3.MultipartBody;
import okhttp3.OkHttpClient;
import okhttp3.Protocol;
import okhttp3.Request;
import okhttp3.RequestBody;
import okhttp3.Response;

/** One confirmed upload. Never retries or logs authenticated requests or private URIs. */
final class PhotoAlbumUploader {
    static final long MAX_BYTES = 20L * 1024 * 1024;
    private static final long MAX_REPLY = 1024 * 1024;
    private static final Set<String> ACTIVE = Collections.newSetFromMap(new ConcurrentHashMap<>());
    private static final Object GUARD_LOCK = new Object();
    enum Result { SUCCESS, REJECTED, UNKNOWN, SESSION_CHANGED, INVALID_FILE, TOO_LARGE, UPLOAD_ERROR }
    interface Callback { void complete(Result result); }
    interface Content { InputStream open(Uri uri) throws IOException; }
    interface Transport {
        JSONObject api(String method, Map<String, String> args, Session.Snapshot snapshot, BooleanSupplier current) throws Exception;
        JSONObject upload(HttpUrl url, File file, String mime, BooleanSupplier current) throws Exception;
    }
    private final Context app;
    private final Content content;
    private final Transport transport;
    private final Handler main = new Handler(Looper.getMainLooper());

    PhotoAlbumUploader(Context context) {
        this(context, uri -> context.getApplicationContext().getContentResolver().openInputStream(uri), new HttpTransport());
    }
    PhotoAlbumUploader(Context context, Content content, Transport transport) {
        this.app = context.getApplicationContext(); this.content = content; this.transport = transport;
    }

    /** A marker means an earlier save may have succeeded. Refresh the album before acknowledging it. */
    boolean isBlocked(long albumId) {
        String key = markerKey(Session.snapshot(app).userId, albumId);
        synchronized (GUARD_LOCK) { return key == null || prefs().getBoolean(key, false); }
    }
    boolean acknowledgeUnknown(long albumId) {
        synchronized (Session.class) {
            String key = markerKey(Session.snapshot(app).userId, albumId);
            synchronized (GUARD_LOCK) {
                return key != null && !ACTIVE.contains(key) && prefs().edit().remove(key).commit();
            }
        }
    }

    /** Caller must have confirmed the specific file and album; completion is always on the main thread. */
    boolean upload(Uri uri, long albumId, Callback callback) {
        if (uri == null || !"content".equals(uri.getScheme()) || callback == null) return false;
        Session.Snapshot snapshot = Session.snapshot(app);
        String key = markerKey(snapshot.userId, albumId);
        synchronized (GUARD_LOCK) {
            if (key == null || snapshot.token == null || snapshot.token.isEmpty() || snapshot.generation != Session.generation()
                    || prefs().getBoolean(key, false) || !ACTIVE.add(key)) return false;
        }
        try { new Thread(() -> run(uri, albumId, snapshot, key, callback), "photo-album-upload").start(); }
        catch (RuntimeException failure) { synchronized (GUARD_LOCK) { ACTIVE.remove(key); } return false; }
        return true;
    }

    private void run(Uri uri, long album, Session.Snapshot snapshot, String key, Callback callback) {
        File file = null;
        Result outcome = Result.UPLOAD_ERROR;
        boolean saveMarked = false;
        BooleanSupplier current = () -> snapshot.generation == Session.generation();
        try {
            if (!current.getAsBoolean()) throw new SessionChanged();
            file = File.createTempFile("album-photo-", ".tmp", app.getCacheDir());
            try (InputStream input = content.open(uri); FileOutputStream out = new FileOutputStream(file)) {
                if (input == null) throw new InvalidFile();
                copy(input, out, current);
            }
            String mime = imageType(file);
            if (mime == null) throw new InvalidFile();
            if (!current.getAsBoolean()) throw new SessionChanged();
            Map<String, String> params = new LinkedHashMap<>();
            params.put("album_id", Long.toString(album));
            JSONObject serverRoot = transport.api("photos.getUploadServer", params, snapshot, current);
            JSONObject server = serverRoot.optJSONObject("response");
            if (server == null) throw new IOException();
            HttpUrl url = HttpUrl.parse(server.optString("upload_url", ""));
            if (!allowedUpload(url)) throw new IOException();
            if (!current.getAsBoolean()) throw new SessionChanged();
            JSONObject uploaded = transport.upload(url, file, mime, current);
            String serverId = uploaded.optString("server", ""), photos = uploaded.optString("photos_list", ""), hash = uploaded.optString("hash", "");
            if (!serverId.matches("[0-9]{1,20}") || hash.isEmpty() || hash.length() > 512 || photos.length() > MAX_REPLY
                    || new JSONArray(photos).length() == 0) throw new IOException();
            if (!current.getAsBoolean()) throw new SessionChanged();
            params.clear(); params.put("album_id", Long.toString(album)); params.put("server", serverId);
            params.put("photos_list", photos); params.put("hash", hash);
            // Written before dispatch: an interrupted process must never silently repeat a save.
            synchronized (GUARD_LOCK) {
                if (!prefs().edit().putBoolean(key, true).commit()) throw new IOException();
            }
            saveMarked = true;
            if (!current.getAsBoolean()) throw new SessionChanged();
            JSONObject saved = transport.api("photos.save", params, snapshot, current);
            if (!current.getAsBoolean()) throw new SessionChanged();
            JSONArray result = saved.optJSONArray("response");
            JSONObject photo = result == null ? null : result.optJSONObject(0);
            if (photo != null && photo.optLong("id") > 0 && photo.optLong("owner_id") == Long.parseLong(snapshot.userId)
                    && photo.optLong("album_id") == album) {
                synchronized (GUARD_LOCK) { prefs().edit().remove(key).commit(); }
                outcome = Result.SUCCESS;
            } else if (definiteRejection(saved.optJSONObject("error"))) {
                synchronized (GUARD_LOCK) { prefs().edit().remove(key).commit(); }
                outcome = Result.REJECTED;
            } else outcome = Result.UNKNOWN;
        } catch (TooLarge e) { outcome = Result.TOO_LARGE; }
        catch (InvalidFile e) { outcome = Result.INVALID_FILE; }
        catch (SessionChanged e) { outcome = saveMarked ? Result.UNKNOWN : Result.SESSION_CHANGED; }
        catch (Exception e) { outcome = saveMarked ? Result.UNKNOWN : current.getAsBoolean() ? Result.UPLOAD_ERROR : Result.SESSION_CHANGED; }
        finally {
            if (file != null) file.delete();
            synchronized (GUARD_LOCK) { ACTIVE.remove(key); }
            Result result = outcome;
            main.post(() -> callback.complete(result));
        }
    }

    private SharedPreferences prefs() { return app.getSharedPreferences("photo_album_save_guard", Context.MODE_PRIVATE); }
    private static String markerKey(String account, long album) {
        if (account == null || !account.matches("[0-9]{1,18}") || album <= 0) return null;
        try {
            byte[] digest = MessageDigest.getInstance("SHA-256").digest((account + ":" + album).getBytes(java.nio.charset.StandardCharsets.UTF_8));
            StringBuilder result = new StringBuilder();
            for (byte b : digest) result.append(String.format(Locale.ROOT, "%02x", b & 255));
            return result.toString();
        } catch (Exception impossible) { throw new AssertionError(impossible); }
    }
    private static void copy(InputStream input, FileOutputStream out, BooleanSupplier current) throws Exception {
        byte[] buffer = new byte[16384]; long total = 0; int count;
        while ((count = input.read(buffer)) != -1) {
            if (!current.getAsBoolean()) throw new SessionChanged();
            if (count > MAX_BYTES - total) throw new TooLarge();
            out.write(buffer, 0, count); total += count;
        }
        if (total == 0) throw new InvalidFile();
    }
    static String imageType(File file) throws IOException {
        byte[] b = new byte[12]; int n;
        try (FileInputStream in = new FileInputStream(file)) { n = in.read(b); }
        if (n >= 3 && (b[0] & 255) == 255 && (b[1] & 255) == 216 && (b[2] & 255) == 255) return "image/jpeg";
        if (n >= 8 && (b[0] & 255) == 137 && b[1] == 80 && b[2] == 78 && b[3] == 71 && b[4] == 13 && b[5] == 10 && b[6] == 26 && b[7] == 10) return "image/png";
        if (n >= 6 && b[0] == 'G' && b[1] == 'I' && b[2] == 'F' && b[3] == '8' && (b[4] == '7' || b[4] == '9') && b[5] == 'a') return "image/gif";
        if (n >= 12 && b[0] == 'R' && b[1] == 'I' && b[2] == 'F' && b[3] == 'F' && b[8] == 'W' && b[9] == 'E' && b[10] == 'B' && b[11] == 'P') return "image/webp";
        return null;
    }
    static boolean allowedUpload(HttpUrl url) {
        if (url == null || !url.isHttps() || url.port() != 443 || !url.username().isEmpty() || !url.password().isEmpty()) return false;
        String host = url.host();
        return host.equals("vk.com") || host.endsWith(".vk.com") || host.equals("vk.ru") || host.endsWith(".vk.ru")
                || host.equals("userapi.com") || host.endsWith(".userapi.com");
    }
    private static boolean definiteRejection(JSONObject error) {
        if (error == null) return false;
        switch (error.optInt("error_code")) {
            case 5: case 6: case 7: case 9: case 15: case 17: case 25: case 29: case 100: return true;
            default: return false;
        }
    }
    private static final class TooLarge extends Exception { }
    private static final class InvalidFile extends Exception { }
    private static final class SessionChanged extends Exception { }

    static final class HttpTransport implements Transport {
        private final OkHttpClient client = new OkHttpClient.Builder().protocols(Collections.singletonList(Protocol.HTTP_1_1))
                .retryOnConnectionFailure(false).followRedirects(false).followSslRedirects(false)
                .connectTimeout(15, TimeUnit.SECONDS).readTimeout(30, TimeUnit.SECONDS).callTimeout(120, TimeUnit.SECONDS)
                .addNetworkInterceptor(chain -> {
                    Response response = chain.proceed(chain.request());
                    return response.code() == 503 ? response.newBuilder().header("Retry-After", "2147483647").build() : response;
                }).build();
        @Override public JSONObject api(String method, Map<String, String> args, Session.Snapshot session, BooleanSupplier current) throws Exception {
            if (!current.getAsBoolean()) throw new SessionChanged();
            LinkedHashMap<String, String> values = new LinkedHashMap<>();
            values.put("v", "5.82"); values.put("lang", Locale.getDefault().getLanguage()); values.put("https", "1");
            values.put("access_token", session.token); values.putAll(args);
            if (session.secret != null && !session.secret.isEmpty()) values.put("sig", signature(method, values, session.secret));
            FormBody.Builder form = new FormBody.Builder();
            for (Map.Entry<String, String> entry : values.entrySet()) form.add(entry.getKey(), entry.getValue());
            return execute(new Request.Builder().url("https://api.vk.com/method/" + method)
                    .header("User-Agent", VKApi.userAgent()).post(form.build()).build(), current);
        }
        @Override public JSONObject upload(HttpUrl url, File file, String mime, BooleanSupplier current) throws Exception {
            RequestBody multipart = new MultipartBody.Builder().setType(MultipartBody.FORM)
                    .addFormDataPart("file1", "photo", RequestBody.create(file, MediaType.parse(mime))).build();
            return execute(new Request.Builder().url(url).post(multipart).build(), current);
        }
        private JSONObject execute(Request request, BooleanSupplier current) throws Exception {
            if (!current.getAsBoolean()) throw new SessionChanged();
            try (Response response = client.newCall(request).execute()) {
                if (!response.isSuccessful() || response.body() == null) throw new IOException();
                if (response.body().source().request(MAX_REPLY + 1) && response.body().source().buffer().size() > MAX_REPLY) throw new IOException();
                return new JSONObject(response.body().string());
            }
        }
        static String signature(String method, LinkedHashMap<String, String> args, String secret) throws Exception {
            StringBuilder text = new StringBuilder("/method/").append(method).append('?');
            for (Map.Entry<String, String> entry : args.entrySet()) {
                if (text.charAt(text.length() - 1) != '?') text.append('&');
                text.append(entry.getKey()).append('=').append(entry.getValue());
            }
            byte[] digest = MessageDigest.getInstance("MD5").digest(text.append(secret).toString().getBytes(java.nio.charset.StandardCharsets.UTF_8));
            StringBuilder result = new StringBuilder();
            for (byte b : digest) result.append(String.format(Locale.ROOT, "%02x", b & 255));
            return result.toString();
        }
    }
}
