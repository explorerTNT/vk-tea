package com.vktea.audio;

import android.app.PendingIntent;
import android.appwidget.AppWidgetManager;
import android.appwidget.AppWidgetProvider;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.net.Uri;
import android.view.View;
import android.widget.RemoteViews;

import androidx.annotation.Nullable;
import androidx.media3.common.MediaItem;
import androidx.media3.common.Player;
import androidx.media3.common.util.UnstableApi;

import com.vktea.MainActivity;
import com.vktea.R;
import com.vktea.auth.Session;

/** A passive view of the existing service; widget updates never bind or start it. */
@androidx.annotation.OptIn(markerClass = UnstableApi.class)
public final class AudioWidgetProvider extends AppWidgetProvider {
    static final String ACTION_TOGGLE = "com.vktea.audio.widget.TOGGLE";
    static final String EXTRA_GENERATION = "generation";
    static final String EXTRA_MEDIA_ID = "media_id";
    private static final Object LOCK = new Object();
    @Nullable private static Snapshot current;
    @Nullable private static Object source;

    static final class Snapshot {
        final long generation;
        final String account, mediaId, title, artist;
        final boolean playing;
        Snapshot(long generation, String account, String mediaId, String title, String artist, boolean playing) {
            this.generation = generation; this.account = account; this.mediaId = mediaId;
            this.title = title; this.artist = artist; this.playing = playing;
        }
    }

    @Override public void onUpdate(Context context, AppWidgetManager manager, int[] ids) {
        synchronized (LOCK) { render(context, manager, ids, valid(context, current) ? current : null); }
    }

    static void publish(Context context, Object owner, String account, Player player) {
        if (account == null || account.isEmpty()) return;
        long generation = Session.generation();
        MediaItem item = player.getCurrentMediaItem();
        Snapshot next = item == null || item.mediaId.isEmpty() ? null : new Snapshot(generation,
                account, item.mediaId, text(item.mediaMetadata.title), text(item.mediaMetadata.artist),
                player.getPlayWhenReady());
        synchronized (LOCK) {
            if (generation != Session.generation() || !Session.isAuthorized(context)
                    || !account.equals(Session.getUserId(context))) return;
            source = owner;
            current = next;
            renderAll(context, next);
        }
    }

    /** Called synchronously by Session on a change, including when the player is absent. */
    public static void clear(Context context) {
        synchronized (LOCK) { source = null; current = null; renderAll(context, null); }
    }

    static void clearFromService(Context context, Object owner) {
        synchronized (LOCK) {
            if (source != owner) return;
            source = null; current = null; renderAll(context, null);
        }
    }

    static void refresh(Context context) {
        synchronized (LOCK) { renderAll(context, valid(context, current) ? current : null); }
    }

    static boolean matches(Context context, long generation, String mediaId) {
        synchronized (LOCK) {
            return valid(context, current) && generation == current.generation
                    && current.mediaId.equals(mediaId);
        }
    }

    private static boolean valid(Context context, @Nullable Snapshot state) {
        return state != null && state.generation == Session.generation()
                && Session.isAuthorized(context) && state.account.equals(Session.getUserId(context));
    }

    private static void renderAll(Context context, @Nullable Snapshot snapshot) {
        AppWidgetManager manager = AppWidgetManager.getInstance(context);
        int[] ids = manager.getAppWidgetIds(new ComponentName(context, AudioWidgetProvider.class));
        render(context, manager, ids, snapshot);
    }

    private static void render(Context context, AppWidgetManager manager, int[] ids, @Nullable Snapshot state) {
        for (int id : ids) {
            RemoteViews views = new RemoteViews(context.getPackageName(), R.layout.widget_audio_player);
            views.setTextViewText(R.id.widget_audio_title, state == null || state.title.isEmpty()
                    ? context.getString(R.string.audio_widget_empty) : state.title);
            views.setTextViewText(R.id.widget_audio_artist, state == null ? "" : state.artist.isEmpty()
                    ? context.getString(R.string.audio_widget_unknown_artist) : state.artist);
            views.setViewVisibility(R.id.widget_audio_toggle, state == null ? View.INVISIBLE : View.VISIBLE);
            views.setImageViewResource(R.id.widget_audio_toggle, state != null && state.playing
                    ? R.drawable.audio_mini_pause : R.drawable.audio_mini_play);
            views.setContentDescription(R.id.widget_audio_toggle, context.getString(state != null && state.playing
                    ? R.string.audio_player_pause : R.string.audio_player_play));
            Intent open = new Intent(context, MainActivity.class).setAction(AudioPlayback.ACTION_OPEN_AUDIO)
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TOP);
            views.setOnClickPendingIntent(R.id.widget_audio_open, PendingIntent.getActivity(context, id, open,
                    PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE));
            PendingIntent toggle = null;
            if (state != null) {
                Intent command = new Intent(context, AudioWidgetActionReceiver.class).setAction(ACTION_TOGGLE)
                        .setData(new Uri.Builder().scheme("vktea-widget").authority("toggle")
                                .appendPath(String.valueOf(id)).appendPath(String.valueOf(state.generation))
                                .appendPath(state.mediaId).build())
                        .putExtra(EXTRA_GENERATION, state.generation).putExtra(EXTRA_MEDIA_ID, state.mediaId);
                toggle = PendingIntent.getBroadcast(context, id, command,
                        PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
            }
            views.setOnClickPendingIntent(R.id.widget_audio_toggle, toggle);
            manager.updateAppWidget(id, views);
        }
    }

    private static String text(@Nullable CharSequence value) { return value == null ? "" : value.toString(); }
}
