package com.vktea.friends;

import android.content.Context;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import com.vktea.api.VKApi;
import com.vktea.auth.Session;
import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.TimeUnit;
import okhttp3.Call;
import okhttp3.HttpUrl;
import okhttp3.OkHttpClient;
import okhttp3.Protocol;
import okhttp3.Response;
import okhttp3.ResponseBody;

/** VK-only read transport: no payload logging, redirects, automatic retries or account mutations. */
final class VkFriendsRepository implements FriendsRepository {
    static final int PAGE_SIZE = 1000;
    private static final long MAX_RESPONSE_BYTES = 4 * 1024 * 1024;
    private static final long MAX_LOAD_MILLIS = 120_000;
    private static final int MAX_RAW_ITEMS = 100_000;
    private static final String FIELDS = "photo_200,photo_100,photo_50,online,online_app,last_seen,status,bdate";
    interface Sessions { Snapshot get(); }
    static final class Snapshot {
        final String token, secret, user;
        final long generation;
        Snapshot(String token, String secret, String user) {
            this(token, secret, user, -1);
        }
        Snapshot(String token, String secret, String user, long generation) {
            this.token = token == null ? "" : token; this.secret = secret == null ? "" : secret; this.user = user == null ? "" : user;
            this.generation = generation;
        }
        boolean matches(Snapshot other) { return other != null && generation == other.generation && token.equals(other.token) && secret.equals(other.secret) && user.equals(other.user); }
    }
    private final OkHttpClient client;
    private final HttpUrl endpoint;
    private final Sessions sessions;
    private final Handler main = new Handler(Looper.getMainLooper());
    private final Set<Request> loads = ConcurrentHashMap.newKeySet();
    private final Runnable sessionListener;
    private volatile boolean closed;

    VkFriendsRepository(Context context) {
        this(new OkHttpClient(), HttpUrl.get("https://api.vk.com/"),
                () -> {
                    Session.Snapshot current = Session.snapshot(context);
                    return new Snapshot(current.token, current.secret, current.userId, current.generation);
                }, true);
    }
    /** Production fixes the destination above; the package-local transport seam keeps tests offline. */
    VkFriendsRepository(OkHttpClient original, HttpUrl endpoint, Sessions sessions) {
        this(original, endpoint, sessions, false);
    }
    private VkFriendsRepository(OkHttpClient original, HttpUrl endpoint, Sessions sessions, boolean observeSession) {
        this.endpoint = endpoint; this.sessions = sessions;
        client = original.newBuilder().protocols(Collections.singletonList(Protocol.HTTP_1_1))
                .retryOnConnectionFailure(false).followRedirects(false).followSslRedirects(false)
                .connectTimeout(15, TimeUnit.SECONDS).readTimeout(20, TimeUnit.SECONDS).callTimeout(30, TimeUnit.SECONDS)
                .addNetworkInterceptor(chain -> {
                    Response response = chain.proceed(chain.request());
                    return response.code() == 503 ? response.newBuilder().header("Retry-After", "2147483647").build() : response;
                }).build();
        sessionListener = observeSession ? () -> {
            long currentGeneration = Session.generation();
            for (Request load : loads) {
                if (load instanceof Load && ((Load) load).snapshot.generation != currentGeneration) load.cancel();
                if (load instanceof ListsLoad && ((ListsLoad) load).snapshot.generation != currentGeneration) load.cancel();
            }
        } : null;
        if (sessionListener != null) Session.addChangeListener(sessionListener);
    }
    @Override public Request load(Callback<List<Friend>> callback) {
        Snapshot current = sessions.get();
        Load load = new Load(callback, current == null ? new Snapshot("", "", "") : current, -1);
        loads.add(load);
        if (closed) load.cancel(); else main.post(load.next);
        return load;
    }
    @Override public Request loadList(long listId, Callback<List<Friend>> callback) {
        if (listId < 0) {
            java.util.concurrent.atomic.AtomicBoolean canceled = new java.util.concurrent.atomic.AtomicBoolean();
            main.post(() -> { if (!canceled.get() && !closed) callback.error(new FriendsError(FriendsError.Kind.MALFORMED)); });
            return () -> canceled.set(true);
        }
        Snapshot current = sessions.get();
        Load load = new Load(callback, current == null ? new Snapshot("", "", "") : current, listId);
        loads.add(load);
        if (closed) load.cancel(); else main.post(load.next);
        return load;
    }
    @Override public Request loadLists(Callback<List<FriendList>> callback) {
        Snapshot current = sessions.get();
        ListsLoad load = new ListsLoad(callback, current == null ? new Snapshot("", "", "") : current);
        loads.add(load);
        if (closed) load.cancel(); else main.post(load::start);
        return load;
    }
    @Override public void close() {
        closed = true;
        if (sessionListener != null) Session.removeChangeListener(sessionListener);
        for (Request load : loads) load.cancel();
    }

    private final class Load implements Request {
        final Callback<List<Friend>> callback;
        final Snapshot snapshot;
        final long listId;
        final LinkedHashMap<Long, Friend> items = new LinkedHashMap<>();
        final long started = SystemClock.elapsedRealtime();
        final Runnable next = this::page;
        volatile boolean canceled, finished;
        volatile Call call;
        int offset;
        int expectedTotal = -1;
        Load(Callback<List<Friend>> callback, Snapshot snapshot, long listId) { this.callback = callback; this.snapshot = snapshot; this.listId = listId; }
        private boolean active() { return !canceled && !finished && !closed; }
        void page() {
            if (!active()) return;
            long userId;
            try { userId = Long.parseLong(snapshot.user); }
            catch (NumberFormatException ignored) { finish(null, new FriendsError(FriendsError.Kind.AUTH)); return; }
            if (userId <= 0 || snapshot.token.isEmpty() || !snapshot.matches(sessions.get())) {
                finish(null, new FriendsError(FriendsError.Kind.AUTH)); return;
            }
            if (SystemClock.elapsedRealtime() - started > MAX_LOAD_MILLIS) { finish(null, new FriendsError(FriendsError.Kind.NETWORK)); return; }
            LinkedHashMap<String, String> params = new LinkedHashMap<>();
            params.put("v", "5.82"); params.put("lang", Locale.getDefault().getLanguage()); params.put("https", "1");
            params.put("access_token", snapshot.token); params.put("user_id", Long.toString(userId));
            if (listId >= 0) params.put("list_id", Long.toString(listId));
            params.put("order", "hints"); params.put("fields", FIELDS);
            params.put("count", Integer.toString(PAGE_SIZE)); params.put("offset", Integer.toString(offset));
            HttpUrl.Builder url = endpoint.newBuilder().addPathSegments("method/friends.get");
            for (Map.Entry<String, String> field : params.entrySet()) url.addQueryParameter(field.getKey(), field.getValue());
            if (!snapshot.secret.isEmpty()) url.addQueryParameter("sig", signature("friends.get", params, snapshot.secret));
            call = client.newCall(new okhttp3.Request.Builder().url(url.build()).header("User-Agent", VKApi.userAgent()).get().build());
            synchronized (Session.class) {
            if (!active()) { call.cancel(); return; }
            if (!snapshot.matches(sessions.get())) { call.cancel(); finish(null, new FriendsError(FriendsError.Kind.AUTH)); return; }
            call.enqueue(new okhttp3.Callback() {
                @Override public void onFailure(Call failed, IOException ignored) { deliver(null, new FriendsError(FriendsError.Kind.NETWORK)); }
                @Override public void onResponse(Call completed, Response response) {
                    try (Response received = response) {
                        if (!received.isSuccessful()) {
                            FriendsError.Kind kind = received.code() == 429 ? FriendsError.Kind.RATE_LIMITED
                                    : received.code() == 401 ? FriendsError.Kind.AUTH : received.code() == 403 ? FriendsError.Kind.ACCESS : FriendsError.Kind.HTTP;
                            deliver(null, new FriendsError(kind, 0, received.code())); return;
                        }
                        ResponseBody body = received.body();
                        if (body == null || body.source().request(MAX_RESPONSE_BYTES + 1) && body.source().buffer().size() > MAX_RESPONSE_BYTES) {
                            deliver(null, new FriendsError(FriendsError.Kind.MALFORMED)); return;
                        }
                        JSONObject root = new JSONObject(body.string());
                        JSONObject error = root.optJSONObject("error");
                        if (error != null) deliver(null, apiError(error.optInt("error_code", 0)));
                        else deliver(parse(root), null);
                    } catch (IOException ignored) { deliver(null, new FriendsError(FriendsError.Kind.NETWORK)); }
                    catch (JSONException | RuntimeException ignored) { deliver(null, new FriendsError(FriendsError.Kind.MALFORMED)); }
                }
            });
            }
        }
        void deliver(Page page, FriendsError failure) {
            main.post(() -> {
                if (!active()) return;
                call = null;
                if (!snapshot.matches(sessions.get())) { finish(null, new FriendsError(FriendsError.Kind.AUTH)); return; }
                if (failure != null) { finish(null, failure); return; }
                if (SystemClock.elapsedRealtime() - started > MAX_LOAD_MILLIS) { finish(null, new FriendsError(FriendsError.Kind.NETWORK)); return; }
                if (expectedTotal < 0) expectedTotal = page.total;
                if (page.total != expectedTotal || page.consumed == 0 && offset < page.total
                        || (long) offset + page.consumed > page.total
                        || (long) offset + page.consumed > MAX_RAW_ITEMS) {
                    finish(null, new FriendsError(FriendsError.Kind.MALFORMED)); return;
                }
                for (Friend friend : page.items) items.putIfAbsent(friend.id, friend);
                offset += page.consumed;
                if (offset >= page.total) finish(Collections.unmodifiableList(new ArrayList<>(items.values())), null);
                else main.postDelayed(next, 350);
            });
        }
        void finish(List<Friend> value, FriendsError failure) {
            if (!active()) return;
            finished = true; loads.remove(this); main.removeCallbacks(next);
            if (failure != null) callback.error(failure); else callback.success(value);
        }
        @Override public void cancel() {
            canceled = true; main.removeCallbacks(next);
            Call active = call; if (active != null) active.cancel();
            loads.remove(this);
        }
    }

    /** friends.getLists returns the complete catalog in one response; it has no offset parameter. */
    private final class ListsLoad implements Request {
        final Callback<List<FriendList>> callback;
        final Snapshot snapshot;
        volatile boolean canceled, finished;
        volatile Call call;
        ListsLoad(Callback<List<FriendList>> callback, Snapshot snapshot) {
            this.callback = callback; this.snapshot = snapshot;
        }
        private boolean active() { return !canceled && !finished && !closed; }
        void start() {
            if (!active()) return;
            long userId;
            try { userId = Long.parseLong(snapshot.user); }
            catch (NumberFormatException ignored) { finish(null, new FriendsError(FriendsError.Kind.AUTH)); return; }
            if (userId <= 0 || snapshot.token.isEmpty() || !snapshot.matches(sessions.get())) {
                finish(null, new FriendsError(FriendsError.Kind.AUTH)); return;
            }
            LinkedHashMap<String, String> params = new LinkedHashMap<>();
            params.put("v", "5.82"); params.put("lang", Locale.getDefault().getLanguage()); params.put("https", "1");
            params.put("access_token", snapshot.token); params.put("user_id", Long.toString(userId));
            params.put("return_system", "1");
            HttpUrl.Builder url = endpoint.newBuilder().addPathSegments("method/friends.getLists");
            for (Map.Entry<String, String> field : params.entrySet()) url.addQueryParameter(field.getKey(), field.getValue());
            if (!snapshot.secret.isEmpty()) url.addQueryParameter("sig", signature("friends.getLists", params, snapshot.secret));
            call = client.newCall(new okhttp3.Request.Builder().url(url.build()).header("User-Agent", VKApi.userAgent()).get().build());
            synchronized (Session.class) {
                if (!active()) { call.cancel(); return; }
                if (!snapshot.matches(sessions.get())) { call.cancel(); finish(null, new FriendsError(FriendsError.Kind.AUTH)); return; }
                call.enqueue(new okhttp3.Callback() {
                    @Override public void onFailure(Call failed, IOException ignored) { deliver(null, new FriendsError(FriendsError.Kind.NETWORK)); }
                    @Override public void onResponse(Call completed, Response response) {
                        try (Response received = response) {
                            if (!received.isSuccessful()) {
                                FriendsError.Kind kind = received.code() == 429 ? FriendsError.Kind.RATE_LIMITED
                                        : received.code() == 401 ? FriendsError.Kind.AUTH : received.code() == 403 ? FriendsError.Kind.ACCESS : FriendsError.Kind.HTTP;
                                deliver(null, new FriendsError(kind, 0, received.code())); return;
                            }
                            ResponseBody body = received.body();
                            if (body == null || body.source().request(MAX_RESPONSE_BYTES + 1)
                                    && body.source().buffer().size() > MAX_RESPONSE_BYTES) {
                                deliver(null, new FriendsError(FriendsError.Kind.MALFORMED)); return;
                            }
                            JSONObject root = new JSONObject(body.string());
                            JSONObject error = root.optJSONObject("error");
                            if (error != null) deliver(null, apiError(error.optInt("error_code", 0)));
                            else deliver(parseLists(root), null);
                        } catch (IOException ignored) { deliver(null, new FriendsError(FriendsError.Kind.NETWORK)); }
                        catch (JSONException | RuntimeException ignored) { deliver(null, new FriendsError(FriendsError.Kind.MALFORMED)); }
                    }
                });
            }
        }
        void deliver(List<FriendList> value, FriendsError failure) {
            main.post(() -> {
                if (!active()) return;
                call = null;
                if (!snapshot.matches(sessions.get())) { finish(null, new FriendsError(FriendsError.Kind.AUTH)); return; }
                finish(value, failure);
            });
        }
        void finish(List<FriendList> value, FriendsError failure) {
            if (!active()) return;
            finished = true; loads.remove(this);
            if (failure != null) callback.error(failure); else callback.success(value);
        }
        @Override public void cancel() {
            canceled = true;
            Call active = call; if (active != null) active.cancel();
            loads.remove(this);
        }
    }

    private static List<FriendList> parseLists(JSONObject root) throws JSONException {
        JSONObject response = root.getJSONObject("response");
        JSONArray rows = response.getJSONArray("items");
        long count = response.optLong("count", -1);
        if (count < 0 || count > MAX_RAW_ITEMS || count != rows.length()) throw new JSONException("Invalid list catalog");
        LinkedHashMap<Long, FriendList> lists = new LinkedHashMap<>();
        for (int i = 0; i < rows.length(); i++) {
            JSONObject row = rows.getJSONObject(i);
            Object rawId = row.opt("id"), rawName = row.opt("name");
            if (!(rawId instanceof Number) || !rawId.toString().matches("[0-9]{1,19}") || !(rawName instanceof String))
                throw new JSONException("Invalid friend list");
            long id;
            try { id = Long.parseLong(rawId.toString()); }
            catch (NumberFormatException ignored) { throw new JSONException("Invalid friend list"); }
            String name = (String) rawName;
            if (id < 0 || name.trim().isEmpty() || name.length() > 256 || hasControls(name) || lists.containsKey(id))
                throw new JSONException("Invalid friend list");
            lists.put(id, new FriendList(id, name));
        }
        return Collections.unmodifiableList(new ArrayList<>(lists.values()));
    }

    private static boolean hasControls(String value) {
        for (int i = 0; i < value.length(); i++) if (Character.isISOControl(value.charAt(i))) return true;
        return false;
    }
    private static final class Page {
        final int total, consumed;
        final List<Friend> items;
        Page(int total, int consumed, List<Friend> items) { this.total = total; this.consumed = consumed; this.items = items; }
    }
    private static Page parse(JSONObject root) throws JSONException {
        JSONObject response = root.getJSONObject("response");
        long count = response.optLong("count", -1);
        JSONArray rows = response.getJSONArray("items");
        if (count < 0 || count > MAX_RAW_ITEMS || rows.length() > PAGE_SIZE) throw new JSONException("Invalid page");
        List<Friend> items = new ArrayList<>();
        for (int index = 0; index < rows.length(); index++) { Friend row = Friend.parse(rows.optJSONObject(index)); if (row != null) items.add(row); }
        return new Page((int) count, rows.length(), items);
    }
    private static FriendsError apiError(int code) {
        FriendsError.Kind kind;
        switch (code) {
            case 5: case 17: case 25: kind = FriendsError.Kind.AUTH; break;
            case 7: case 15: case 20: case 23: case 200: case 201: kind = FriendsError.Kind.ACCESS; break;
            case 6: case 9: case 29: case 1105: kind = FriendsError.Kind.RATE_LIMITED; break;
            default: kind = FriendsError.Kind.API;
        }
        return new FriendsError(kind, code, 0);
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
