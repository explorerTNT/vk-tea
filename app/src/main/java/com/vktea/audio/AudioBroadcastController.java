package com.vktea.audio;

import android.content.Context;
import android.os.Handler;
import android.os.Looper;
import android.widget.Toast;

import androidx.annotation.Nullable;
import androidx.media3.common.MediaItem;
import androidx.media3.common.Player;

import com.vktea.R;
import com.vktea.api.VKApi;
import com.vktea.auth.Session;

import org.json.JSONArray;
import org.json.JSONObject;
import java.util.function.BooleanSupplier;

/** An explicitly enabled, in-memory Coffee-style audio status for the current VK account. */
final class AudioBroadcastController implements Player.Listener, AutoCloseable {
    interface Transport {
        void send(@Nullable String audio, long target, BooleanSupplier guard, VKApi.Callback callback);
    }

    private static final long TRACK_DEBOUNCE_MS = 2000;
    private static AudioBroadcastController active;
    private static boolean globallyInFlight;
    private final Context context;
    private final Player player;
    private final Handler handler;
    private final Transport transport;
    private final long generation;
    private final long account;
    private boolean desired;
    private boolean pending;
    private volatile boolean closed;
    private volatile long revision;
    private boolean explicit;
    private boolean uncertain;
    @Nullable private String sent;
    @Nullable private String submitted;
    private final Runnable update = this::submit;

    AudioBroadcastController(Context context, Player player) {
        this(context, player, new Handler(Looper.getMainLooper()), (audio, target, guard, callback) ->
                VKApi.mutateGuarded(context.getApplicationContext(), "audio.setBroadcast",
                        (audio == null ? "" : "audio=" + audio + "&") + "target_ids=" + target, callback, guard));
    }

    AudioBroadcastController(Context context, Player player, Handler handler, Transport transport) {
        this.context = context.getApplicationContext();
        this.player = player;
        this.handler = handler;
        this.transport = transport;
        Session.Snapshot snapshot = Session.snapshot(this.context);
        generation = snapshot.generation;
        long id;
        try { id = Long.parseLong(snapshot.userId); }
        catch (RuntimeException invalid) { id = 0; }
        account = id;
        active = this;
        player.addListener(this);
    }

    @Nullable static AudioBroadcastController current() {
        return active != null && active.available() ? active : null;
    }

    boolean isEnabled() { return desired || uncertain; }
    boolean isPending() { return pending || globallyInFlight; }

    boolean setEnabled(boolean value, @Nullable String expectedMediaId) {
        if (!available() || pending || globallyInFlight) return false;
        MediaItem item = player.getCurrentMediaItem();
        if (value && (item == null || !item.mediaId.equals(expectedMediaId)
                || VkAudioIds.apiId(item.mediaId) == null)) return false;
        desired = value;
        revision++;
        uncertain = false;
        explicit = true;
        handler.removeCallbacks(update);
        submit();
        return true;
    }

    @Override public void onMediaItemTransition(@Nullable MediaItem mediaItem, int reason) {
        if (!available() || !desired) return;
        revision++;
        handler.removeCallbacks(update);
        handler.postDelayed(update, TRACK_DEBOUNCE_MS);
    }

    private boolean available() {
        return !closed && account > 0 && generation == Session.generation()
                && Session.isAuthorized(context) && Long.toString(account).equals(Session.getUserId(context));
    }

    @Nullable private String wanted() {
        MediaItem item = player.getCurrentMediaItem();
        return desired && item != null ? VkAudioIds.apiId(item.mediaId) : null;
    }

    private void submit() {
        if (!available() || pending || globallyInFlight) return;
        String audio = wanted();
        if (!explicit && java.util.Objects.equals(audio, sent)) return;
        submitted = audio;
        long dispatchedRevision = revision;
        pending = globallyInFlight = true;
        synchronized (Session.class) {
            if (!available()) { pending = globallyInFlight = false; return; }
            try {
                transport.send(audio, account, () -> !closed && revision == dispatchedRevision
                        && Session.generation() == generation, new VKApi.Callback() {
                    @Override public void success(JSONObject response) { finish(response, null); }
                    @Override public void error(Exception error) { finish(null, error); }
                });
            } catch (RuntimeException error) {
                finish(null, error);
            }
        }
    }

    private void finish(@Nullable JSONObject response, @Nullable Exception error) {
        pending = false;
        globallyInFlight = false;
        if (!available()) return;
        if (error instanceof VKApi.RequestSuppressedException) {
            if (desired && sent == null && wanted() == null) {
                desired = explicit = false;
                Toast.makeText(context, R.string.audio_broadcast_unavailable, Toast.LENGTH_LONG).show();
                return;
            }
            handler.removeCallbacks(update);
            handler.postDelayed(update, TRACK_DEBOUNCE_MS);
            return;
        }
        if (error != null || !confirms(response, account)) {
            desired = false;
            uncertain = true;
            explicit = false;
            handler.removeCallbacks(update);
            Toast.makeText(context, R.string.audio_broadcast_unknown, Toast.LENGTH_LONG).show();
            return;
        }
        sent = submitted;
        uncertain = false;
        if (explicit) {
            Toast.makeText(context, desired ? R.string.audio_broadcast_enabled : R.string.audio_broadcast_disabled,
                    Toast.LENGTH_SHORT).show();
        }
        explicit = false;
        if (!java.util.Objects.equals(wanted(), sent)) {
            handler.removeCallbacks(update);
            handler.postDelayed(update, TRACK_DEBOUNCE_MS);
        }
    }

    static boolean confirms(@Nullable JSONObject root, long target) {
        if (root == null) return false;
        Object value = root.opt("response");
        if (Boolean.TRUE.equals(value)) return true;
        if (value instanceof Number) return ((Number) value).doubleValue() == 1.0;
        if (value instanceof JSONArray) {
            JSONArray targets = (JSONArray) value;
            for (int i = 0; i < targets.length(); i++) {
                Object id = targets.opt(i);
                if ((id instanceof Integer || id instanceof Long) && ((Number) id).longValue() == target) return true;
            }
        }
        return false;
    }

    @Override public void close() {
        if (closed) return;
        closed = true;
        revision++;
        desired = false;
        handler.removeCallbacks(update);
        player.removeListener(this);
        if (active == this) active = null;
    }
}
