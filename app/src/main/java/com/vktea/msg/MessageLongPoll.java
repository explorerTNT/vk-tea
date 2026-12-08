package com.vktea.msg;

import android.content.Context;
import android.os.Handler;
import android.os.Looper;

import com.vktea.api.VKApi;
import com.vktea.auth.Session;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.io.IOException;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.Set;
import java.util.concurrent.TimeUnit;

import okhttp3.Call;
import okhttp3.Callback;
import okhttp3.HttpUrl;
import okhttp3.OkHttpClient;
import okhttp3.Request;
import okhttp3.Response;

/** One foreground long-poll connection shared by visible screens. No credentials are logged. */
public final class MessageLongPoll {
    public interface Listener {
        void onMessagesChanged();
        /** Another user started typing (active=true) or posted a message in the same dialog. */
        default void onPeerActivity(long peerId, int userId, boolean active) { }
    }
    /** Protocol 21 delivers typing events; 3 is the fallback for sessions where it is not served. */
    private static final int VERSION = 21;
    private static final int LEGACY_VERSION = 3;
    private static final int FIRST_COMPOSING = 63;
    private static final int LAST_COMPOSING = 68;
    private static MessageLongPoll instance;
    private final Context context;
    private final Handler main = new Handler(Looper.getMainLooper());
    private final Set<Listener> listeners = new LinkedHashSet<>();
    private final OkHttpClient client = new OkHttpClient.Builder().readTimeout(35, TimeUnit.SECONDS)
            .retryOnConnectionFailure(false).followRedirects(false).followSslRedirects(false).build();
    interface Transport {
        void acquire(VKApi.Callback callback);
        Cancel poll(String server, String key, String ts, PollCallback callback);
        default int version() { return LEGACY_VERSION; }
        /** The server rejected the newer protocol: continue on the fallback one. */
        default void downgrade() { }
    }
    interface Cancel { void cancel(); }
    interface PollCallback { void success(JSONObject response); void failure(); }

    private final Transport transport;
    private final boolean synthetic;
    private Cancel call;
    private int generation;
    private int failures;
    private int protocolFailures;
    private String server, key, ts;
    private int streamVersion;
    private boolean pendingNotification;
    private int notificationGeneration;

    private MessageLongPoll(Context context) {
        this.context = context.getApplicationContext();
        this.transport = new NetworkTransport();
        this.synthetic = false;
    }
    // The isolated test instance never reads or changes a user's session.
    static MessageLongPoll forTesting(Context context, Transport transport) {
        return new MessageLongPoll(context, transport);
    }
    private MessageLongPoll(Context context, Transport transport) {
        this.context = context.getApplicationContext();
        this.transport = transport;
        this.synthetic = true;
    }
    private boolean authorized() { return synthetic || Session.isAuthorized(context); }
    public static synchronized MessageLongPoll get(Context context) {
        if (instance == null) instance = new MessageLongPoll(context);
        return instance;
    }
    public static synchronized void sessionChanged() {
        if (instance == null) return;
        MessageLongPoll poll = instance;
        if (Looper.myLooper() == Looper.getMainLooper()) poll.resetSession();
        else poll.main.post(poll::resetSession);
    }
    private void resetSession() {
        ++generation;
        if (call != null) call.cancel();
        call = null;
        server = key = ts = null;
        failures = 0;
        protocolFailures = 0;
        if (!listeners.isEmpty() && authorized()) acquire(generation, false);
    }
    public void addListener(Listener listener) {
        if (!listeners.add(listener)) return;
        if (listeners.size() == 1 && authorized()) {
            failures = 0;
            protocolFailures = 0;
            acquire(++generation, false);
        }
    }
    public void removeListener(Listener listener) {
        listeners.remove(listener);
        if (listeners.isEmpty()) {
            ++generation;
            if (call != null) call.cancel();
            call = null;
            server = key = ts = null;
        }
    }
    private boolean active(int current) { return generation == current && !listeners.isEmpty(); }
    private void acquire(int current, boolean preserveTs) {
        if (!active(current)) return;
        transport.acquire(new VKApi.Callback() {
            @Override public void success(JSONObject root) {
                if (!active(current)) return;
                JSONObject data = root == null ? null : root.optJSONObject("response");
                String raw = data == null ? "" : data.optString("server", "");
                HttpUrl endpoint = endpoint(raw);
                String newKey = data == null ? "" : data.optString("key", "");
                String newTs = data == null ? "" : data.optString("ts", "");
                if (endpoint == null || newKey.isEmpty() || newTs.isEmpty()) { retry(current, false); return; }
                int version = transport.version();
                boolean switched = version != streamVersion;
                server = endpoint.toString(); key = newKey;
                // A cursor belongs to one protocol and cannot continue another one.
                if (!preserveTs || ts == null || switched) ts = newTs;
                streamVersion = version;
                failures = 0;
                // A fresh cursor can skip events while disconnected; reload the authoritative state.
                if (!preserveTs || switched) notifyChanged();
                poll(current);
            }
            @Override public void error(Exception error) {
                // Session.save/clear resets the subscription; the obsolete acquisition
                // must not schedule a retry on its own.
                if (error instanceof VKApi.SessionChangedException) return;
                retry(current, false, error instanceof IOException || error instanceof JSONException);
            }
        });
    }
    static HttpUrl endpoint(String raw) {
        if (raw == null || raw.isEmpty()) return null;
        HttpUrl url = HttpUrl.parse(raw.contains("://") ? raw : "https://" + raw);
        if (url == null || !"https".equals(url.scheme()) || url.port() != 443
                || !(url.host().equals("vk.com") || url.host().endsWith(".vk.com"))
                || !url.username().isEmpty() || !url.password().isEmpty()) return null;
        return url;
    }
    private void poll(int current) {
        if (!active(current)) return;
        call = transport.poll(server, key, ts, new PollCallback() {
            @Override public void success(JSONObject data) { main.post(() -> handle(current, data)); }
            @Override public void failure() { main.post(() -> retry(current, true)); }
        });
    }

    private final class NetworkTransport implements Transport {
        /** Set when the newer protocol is not served for this session; kept until the process restarts. */
        private volatile boolean legacy;
        @Override public int version() { return legacy ? LEGACY_VERSION : VERSION; }
        @Override public void downgrade() { legacy = true; }
        @Override public void acquire(VKApi.Callback callback) {
            if (legacy) {
                legacy(callback);
                return;
            }
            VKApi.get(context, "messages.getDiff", "lp_version=21&extended_filters=credentials", new VKApi.Callback() {
                @Override public void success(JSONObject root) {
                    JSONObject data = root == null ? null : root.optJSONObject("response");
                    JSONObject credentials = data == null ? null : data.optJSONObject("credentials");
                    if (credentials == null) { fallback(callback); return; }
                    try {
                        JSONObject shape = new JSONObject();
                        shape.put("server", credentials.optString("server_lp", ""));
                        shape.put("key", credentials.optString("key", ""));
                        shape.put("ts", credentials.optString("ts", ""));
                        callback.success(new JSONObject().put("response", shape));
                    } catch (JSONException impossible) {
                        fallback(callback);
                    }
                }
                @Override public void error(Exception error) {
                    // A dropped connection or a changed session is handled by the polling loop itself.
                    if (error instanceof IOException || error instanceof JSONException
                            || error instanceof VKApi.SessionChangedException) callback.error(error);
                    else fallback(callback);
                }
            }, "5.131");
        }
        private void fallback(VKApi.Callback callback) {
            legacy = true;
            legacy(callback);
        }
        private void legacy(VKApi.Callback callback) {
            VKApi.get(context, "messages.getLongPollServer", "lp_version=3&use_ssl=1", callback);
        }
        @Override public Cancel poll(String server, String key, String ts, PollCallback callback) {
            HttpUrl base = HttpUrl.parse(server);
            if (base == null) { callback.failure(); return () -> { }; }
            boolean old = legacy;
            HttpUrl url = base.newBuilder().addQueryParameter("act", "a_check")
                    .addQueryParameter("key", key).addQueryParameter("ts", ts)
                    .addQueryParameter("wait", "25").addQueryParameter("mode", old ? "10" : "746")
                    .addQueryParameter("version", old ? "3" : "21").build();
            Call request = client.newCall(new Request.Builder().url(url).header("User-Agent", VKApi.userAgent()).build());
            request.enqueue(new Callback() {
                @Override public void onFailure(Call ignored, IOException error) { callback.failure(); }
                @Override public void onResponse(Call ignored, Response response) {
                    try (Response result = response) {
                        if (!result.isSuccessful() || result.body() == null) { callback.failure(); return; }
                        callback.success(new JSONObject(result.body().string()));
                    } catch (Exception error) { callback.failure(); }
                }
            });
            return request::cancel;
        }
    }

    private void handle(int current, JSONObject data) {
        if (!active(current)) return;
        int failed = data.optInt("failed", 0);
        if (failed == 1) {
            String next = data.optString("ts", "");
            if (next.isEmpty()) { retry(current, false); return; }
            ts = next;
            notifyChanged();
            afterProtocolFailure(current, () -> poll(current));
            return;
        }
        if (failed == 2) { afterProtocolFailure(current, () -> acquire(current, true)); return; }
        if (failed == 4) { transport.downgrade(); afterProtocolFailure(current, () -> acquire(current, false)); return; }
        if (failed != 0) { afterProtocolFailure(current, () -> acquire(current, false)); return; }
        String next = data.optString("ts", "");
        JSONArray updates = data.optJSONArray("updates");
        if (next.isEmpty() || updates == null) { retry(current, false); return; }
        ts = next; failures = 0; protocolFailures = 0;
        dispatchActivity(updates);
        if (hasRelevantUpdates(updates)) notifyChanged();
        poll(current);
    }
    /** Typing signals and new messages are handed to the screens before the stored state is reloaded. */
    private void dispatchActivity(JSONArray updates) {
        for (int i = 0; i < updates.length(); i++) {
            JSONArray event = updates.optJSONArray(i);
            if (event == null) continue;
            int code = event.optInt(0, 0);
            if (code >= FIRST_COMPOSING && code <= LAST_COMPOSING) {
                JSONArray users = event.optJSONArray(2);
                if (users == null) continue;
                long peer = event.optLong(1, 0);
                for (int u = 0; u < users.length(); u++) deliver(code, peer, users.optInt(u, 0), true);
            } else if (code == 4 || code == 10004) {
                deliver(code, messagePeer(event), messageUser(event), false);
            } else if (code == 61 || code == 62) {
                deliver(code, activityPeer(event), activityUser(event), true);
            }
        }
    }
    private void deliver(int code, long peer, int user, boolean active) {
        if (peer == 0 || user <= 0 || user >= 2_000_000_000) return;
        android.util.Log.d("VKTea", "lp activity: code=" + code + " chat=" + (peer >= 2_000_000_000L)
                + " listeners=" + listeners.size());
        for (Listener listener : new ArrayList<>(listeners)) {
            listener.onPeerActivity(peer, user, active);
        }
    }
    /** LongPoll v3: [61, msg_id, flags, user_id] and [62, msg_id, flags, peer_id, user_id]; older servers send chat_id instead of peer_id. */
    static long activityPeer(JSONArray event) {
        int code = event.optInt(0, 0);
        if (code == 61) return event.optLong(3, 0);
        if (code != 62) return 0;
        long third = event.optLong(3, 0);
        if (third >= 2_000_000_000L) return third;
        for (int i = event.length() - 1; i >= 5; i--) {
            long value = event.optLong(i, 0);
            if (value >= 2_000_000_000L) return value;
        }
        return 2_000_000_000L + third;
    }
    static int activityUser(JSONArray event) {
        int code = event.optInt(0, 0);
        return code == 61 ? event.optInt(3, 0) : code == 62 ? event.optInt(4, 0) : 0;
    }
    /** New message: v3 [4, msg_id, flags, from_id, ...]; v21 [10004, msg_id, flags, int, peer_id, ...]. */
    static long messagePeer(JSONArray event) {
        return event.optInt(0, 0) == 10004 ? event.optLong(4, 0) : event.optLong(3, 0);
    }
    /** In chats the author of a new message is inside the attached object: v3 at 7, v21 at 8. */
    static int messageUser(JSONArray event) {
        boolean current = event.optInt(0, 0) == 10004;
        JSONObject extra = event.optJSONObject(current ? 8 : 7);
        String from = extra == null ? "" : extra.optString("from", "");
        if (from.matches("-?[1-9][0-9]{0,17}")) {
            long id = Long.parseLong(from);
            return id == (int) id ? (int) id : 0;
        }
        long peer = messagePeer(event);
        return peer == (int) peer ? (int) peer : 0;
    }
    private void afterProtocolFailure(int current, Runnable recovery) {
        protocolFailures = Math.min(6, protocolFailures + 1);
        if (protocolFailures == 1) {
            recovery.run();
            return;
        }
        long delay = Math.min(60_000L, 2_000L << (protocolFailures - 2));
        main.postDelayed(() -> {
            if (active(current)) recovery.run();
        }, delay);
    }
    static boolean hasRelevantUpdates(JSONArray updates) {
        for (int i = 0; i < updates.length(); i++) {
            JSONArray event = updates.optJSONArray(i);
            if (event == null || event.length() == 0) continue;
            int code = event.optInt(0, 0);
            // Typing and ephemeral activity do not change the stored state shown by these screens.
            if (code > 0 && code != 61 && code != 62 && !(code >= FIRST_COMPOSING && code <= LAST_COMPOSING)) return true;
        }
        return false;
    }
    private void notifyChanged() {
        int current = generation;
        if (pendingNotification && notificationGeneration == current) return;
        pendingNotification = true;
        notificationGeneration = current;
        main.postDelayed(() -> {
            if (notificationGeneration != current) return;
            pendingNotification = false;
            if (!active(current)) return;
            for (Listener listener : new ArrayList<>(listeners)) {
                if (!active(current)) break;
                if (listeners.contains(listener)) listener.onMessagesChanged();
            }
        }, 500);
    }
    private void retry(int current, boolean sameServer) {
        retry(current, sameServer, sameServer);
    }
    private void retry(int current, boolean sameServer, boolean recoverable) {
        if (!active(current)) return;
        // Avoid repeatedly requesting an unavailable or unauthorized API method. A dropped
        // long-poll connection itself remains retryable, so connectivity can recover.
        failures = Math.min(6, failures + 1);
        if (!recoverable && failures > 5) return;
        long delay = Math.min(60_000L, 2_000L << (failures - 1));
        main.postDelayed(() -> {
            if (!active(current)) return;
            if (sameServer && server != null && key != null && ts != null) poll(current);
            else acquire(current, false);
        }, delay);
    }
}
