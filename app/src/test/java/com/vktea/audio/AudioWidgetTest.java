package com.vktea.audio;

import static org.junit.Assert.*;
import static org.robolectric.Shadows.shadowOf;

import android.app.Application;
import android.appwidget.AppWidgetManager;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.os.Looper;
import android.view.View;
import android.widget.TextView;

import androidx.core.content.ContextCompat;
import androidx.media3.common.MediaItem;
import androidx.media3.common.MediaMetadata;
import androidx.media3.common.Player;
import androidx.media3.common.util.UnstableApi;

import com.vktea.R;
import com.vktea.auth.Session;

import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.Robolectric;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.annotation.Config;
import org.robolectric.annotation.LooperMode;
import org.robolectric.android.controller.ServiceController;
import org.robolectric.shadows.ShadowAppWidgetManager;
import org.robolectric.util.ReflectionHelpers;

import java.lang.reflect.Proxy;

@UnstableApi
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 28)
@LooperMode(LooperMode.Mode.PAUSED)
public class AudioWidgetTest {
    private Application context;
    private AppWidgetManager manager;
    private ShadowAppWidgetManager widgets;
    private int id;
    private int commands;
    private final Object service = new Object();
    private final BroadcastReceiver sink = new BroadcastReceiver() {
        @Override public void onReceive(Context context, Intent intent) { commands++; }
    };

    @Before public void setup() {
        context = RuntimeEnvironment.getApplication();
        context.getSharedPreferences("session", 0).edit().clear().commit();
        Session.save(context, "synthetic-widget-token", "101");
        shadowOf(context).grantPermissions(context.getPackageName() + ".DYNAMIC_RECEIVER_NOT_EXPORTED_PERMISSION");
        ContextCompat.registerReceiver(context, sink, new IntentFilter(AudioPlaybackService.ACTION_WIDGET_TOGGLE),
                ContextCompat.RECEIVER_NOT_EXPORTED);
        manager = AppWidgetManager.getInstance(context);
        widgets = shadowOf(manager);
        id = widgets.createWidget(AudioWidgetProvider.class, R.layout.widget_audio_player);
        shadowOf(Looper.getMainLooper()).idle();
    }

    @After public void cleanup() {
        context.unregisterReceiver(sink);
        AudioWidgetProvider.clear(context);
        context.getSharedPreferences("session", 0).edit().clear().commit();
    }

    @Test public void publishesOnlyActiveTrackAndClearsWhenServiceEnds() {
        assertEquals(context.getString(R.string.audio_widget_empty), title());
        assertEquals(View.INVISIBLE, view().findViewById(R.id.widget_audio_toggle).getVisibility());
        AudioWidgetProvider.publish(context, service, "101", player("song-1", "Песня", "Артист", true));
        assertEquals("Песня", title());
        assertEquals("Артист", ((TextView) view().findViewById(R.id.widget_audio_artist)).getText().toString());
        assertEquals(View.VISIBLE, view().findViewById(R.id.widget_audio_toggle).getVisibility());
        assertTrue(AudioWidgetProvider.matches(context, Session.generation(), "song-1"));
        AudioWidgetProvider.clearFromService(context, new Object());
        assertEquals("Песня", title());
        AudioWidgetProvider.clearFromService(context, service);
        assertEquals(context.getString(R.string.audio_widget_empty), title());
        assertNull(shadowOf(context).getNextStartedService());
    }

    @Test public void accountChangeClearsAndRejectsOldAction() {
        AudioWidgetProvider.publish(context, service, "101", player("song-1", "Песня", "Артист", false));
        long oldGeneration = Session.generation();
        Session.save(context, "synthetic-other-token", "202");
        assertEquals(context.getString(R.string.audio_widget_empty), title());
        assertFalse(AudioWidgetProvider.matches(context, oldGeneration, "song-1"));
        receiver(oldGeneration, "song-1");
        shadowOf(Looper.getMainLooper()).idle();
        assertEquals(0, commands);
        assertNull(shadowOf(context).getNextStartedService());
    }

    @Test public void actionNeedsCurrentGenerationAndTrackAndDoesNotStartService() {
        AudioWidgetProvider.publish(context, service, "101", player("song-1", "Песня", "Артист", false));
        long generation = Session.generation();
        receiver(generation, "other");
        shadowOf(Looper.getMainLooper()).idle();
        assertEquals(0, commands);
        receiver(generation, "song-1");
        shadowOf(Looper.getMainLooper()).idle();
        assertEquals(1, commands);
        assertNull(shadowOf(context).getNextStartedService());
    }

    @Test public void processStateLossCannotRestartPlaybackFromOldWidget() {
        AudioWidgetProvider.publish(context, service, "101", player("song-1", "Песня", "Артист", false));
        long generation = Session.generation();
        // Simulate the in-memory state loss of a killed process, without touching launcher RemoteViews.
        ReflectionHelpers.setStaticField(AudioWidgetProvider.class, "current", null);
        ReflectionHelpers.setStaticField(AudioWidgetProvider.class, "source", null);
        receiver(generation, "song-1");
        shadowOf(Looper.getMainLooper()).idle();
        assertEquals(0, commands);
        assertEquals(context.getString(R.string.audio_widget_empty), title());
        assertNull(shadowOf(context).getNextStartedService());
    }

    @Test public void activeServiceAcceptsCurrentActionAndRejectsStaleTrack() {
        context.getSharedPreferences("audio_queue", 0).edit().clear().commit();
        ServiceController<AudioPlaybackService> running = Robolectric.buildService(AudioPlaybackService.class).create();
        try {
            AudioPlaybackService service = running.get();
            Player actual = service.onGetSession(AudioSessionCallbackTest.controller(
                    context.getPackageName(), true, false)).getPlayer();
            MediaItem item = new MediaItem.Builder().setMediaId("widget-song")
                    .setUri("content://synthetic.audio/widget").build();
            actual.setMediaItem(item);
            actual.play();
            shadowOf(Looper.getMainLooper()).idle();
            assertTrue(actual.getPlayWhenReady());
            long generation = Session.generation();
            assertTrue(AudioWidgetProvider.matches(context, generation, item.mediaId));
            receiver(generation, "wrong-track");
            shadowOf(Looper.getMainLooper()).idle();
            assertTrue(actual.getPlayWhenReady());
            receiver(generation, item.mediaId);
            shadowOf(Looper.getMainLooper()).idle();
            assertFalse(actual.getPlayWhenReady());
        } finally {
            running.destroy();
        }
    }

    @Test public void sameAccountSessionRefreshRestoresActiveWidget() {
        context.getSharedPreferences("audio_queue", 0).edit().clear().commit();
        ServiceController<AudioPlaybackService> running = Robolectric.buildService(AudioPlaybackService.class).create();
        try {
            AudioPlaybackService active = running.get();
            Player actual = active.onGetSession(AudioSessionCallbackTest.controller(
                    context.getPackageName(), true, false)).getPlayer();
            actual.setMediaItem(new MediaItem.Builder().setMediaId("widget-song")
                    .setUri("content://synthetic.audio/widget").build());
            shadowOf(Looper.getMainLooper()).idle();
            Session.save(context, "new-synthetic-token", "101");
            shadowOf(Looper.getMainLooper()).idle();
            assertTrue(AudioWidgetProvider.matches(context, Session.generation(), "widget-song"));
        } finally {
            running.destroy();
        }
    }

    private void receiver(long generation, String mediaId) {
        new AudioWidgetActionReceiver().onReceive(context, new Intent(AudioWidgetProvider.ACTION_TOGGLE)
                .putExtra(AudioWidgetProvider.EXTRA_GENERATION, generation)
                .putExtra(AudioWidgetProvider.EXTRA_MEDIA_ID, mediaId));
    }
    private View view() { return widgets.getViewFor(id); }
    private String title() { return ((TextView) view().findViewById(R.id.widget_audio_title)).getText().toString(); }

    private static Player player(String id, String title, String artist, boolean playing) {
        MediaItem item = new MediaItem.Builder().setMediaId(id).setMediaMetadata(new MediaMetadata.Builder()
                .setTitle(title).setArtist(artist).build()).build();
        return (Player) Proxy.newProxyInstance(Player.class.getClassLoader(), new Class[]{Player.class},
                (proxy, method, args) -> {
                    if (method.getName().equals("getCurrentMediaItem")) return item;
                    if (method.getName().equals("getPlayWhenReady")) return playing;
                    Class<?> result = method.getReturnType();
                    if (result == boolean.class) return false;
                    if (result == int.class) return 0;
                    if (result == long.class) return 0L;
                    return null;
                });
    }
}
