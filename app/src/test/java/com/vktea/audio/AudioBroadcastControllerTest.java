package com.vktea.audio;

import static org.junit.Assert.*;
import static org.robolectric.Shadows.shadowOf;

import android.app.Application;
import android.content.DialogInterface;
import android.os.Handler;
import android.os.Looper;

import androidx.media3.common.MediaItem;
import androidx.media3.common.Player;
import androidx.appcompat.app.AlertDialog;
import androidx.appcompat.app.AppCompatActivity;

import com.vktea.api.VKApi;
import com.vktea.auth.Session;

import org.json.JSONObject;
import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.Robolectric;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.annotation.Config;
import org.robolectric.annotation.LooperMode;
import org.robolectric.android.controller.ActivityController;
import org.robolectric.shadows.ShadowAlertDialog;

import java.lang.reflect.Proxy;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.function.BooleanSupplier;

@RunWith(RobolectricTestRunner.class)
@Config(sdk = 28)
@LooperMode(LooperMode.Mode.PAUSED)
public class AudioBroadcastControllerTest {
    private Application app;
    private FakePlayer player;
    private FakeTransport transport;
    private AudioBroadcastController controller;

    @Before public void setUp() {
        app = RuntimeEnvironment.getApplication();
        app.getSharedPreferences("session", 0).edit().clear().commit();
        Session.save(app, "synthetic", "42");
        player = new FakePlayer();
        transport = new FakeTransport();
        controller = new AudioBroadcastController(app, player.player, new Handler(Looper.getMainLooper()), transport);
    }

    @After public void tearDown() {
        controller.close();
        app.getSharedPreferences("session", 0).edit().clear().commit();
    }

    @Test public void neverPublishesAtStartupAndRejectsStaleSelection() {
        player.change("vk-audio:5_7");
        tick();
        assertTrue(transport.calls.isEmpty());
        assertFalse(controller.setEnabled(true, "vk-audio:5_8"));
        assertTrue(transport.calls.isEmpty());
        assertTrue(controller.setEnabled(true, "vk-audio:5_7"));
        assertEquals("5_7", transport.calls.get(0).audio);
        assertEquals(42, transport.calls.get(0).target);
        transport.calls.get(0).ok();
        assertTrue(controller.isEnabled());
    }

    @Test public void serializesAndCoalescesTrackChanges() {
        player.change("vk-audio:5_7");
        assertTrue(controller.setEnabled(true, "vk-audio:5_7"));
        player.change("vk-audio:5_8");
        player.change("vk-audio:-5_9");
        tick();
        assertEquals(1, transport.calls.size());
        transport.calls.get(0).ok();
        tick();
        assertEquals(2, transport.calls.size());
        assertEquals("-5_9", transport.calls.get(1).audio);
        transport.calls.get(1).ok();
        assertTrue(controller.setEnabled(false, "vk-audio:-5_9"));
        assertNull(transport.calls.get(2).audio);
        transport.calls.get(2).ok();
        assertFalse(controller.isEnabled());
    }

    @Test public void ambiguousFailureStopsAutomaticUpdatesAndRequiresExplicitClear() {
        player.change("vk-audio:5_7");
        assertTrue(controller.setEnabled(true, "vk-audio:5_7"));
        transport.calls.get(0).callback.error(new java.io.IOException("synthetic"));
        player.change("vk-audio:5_8");
        tick();
        assertEquals(1, transport.calls.size());
        assertTrue(controller.isEnabled()); // Server status is unknown; offer an explicit clear.
        assertTrue(controller.setEnabled(false, "vk-audio:5_8"));
        assertNull(transport.calls.get(1).audio);
        transport.calls.get(1).ok();
        assertFalse(controller.isEnabled());
    }

    @Test public void staleTrackIsSuppressedBeforeDispatchWithoutLosingLatestTrack() {
        player.change("vk-audio:5_7");
        assertTrue(controller.setEnabled(true, "vk-audio:5_7"));
        assertTrue(transport.calls.get(0).guard.getAsBoolean());
        player.change("vk-audio:5_8");
        assertFalse(transport.calls.get(0).guard.getAsBoolean());
        transport.calls.get(0).callback.error(new VKApi.RequestSuppressedException());
        tick();
        assertEquals(2, transport.calls.size());
        assertEquals("5_8", transport.calls.get(1).audio);
        assertTrue(transport.calls.get(1).guard.getAsBoolean());
        transport.calls.get(1).ok();
    }

    @Test public void staleFirstTrackIsNotReplacedByUnrelatedStatusClear() {
        player.change("vk-audio:5_7");
        assertTrue(controller.setEnabled(true, "vk-audio:5_7"));
        player.change("local-file");
        transport.calls.get(0).callback.error(new VKApi.RequestSuppressedException());
        tick();
        assertEquals(1, transport.calls.size());
        assertFalse(controller.isEnabled());
    }

    @Test public void accountChangeDisablesQueuedWorkAndRejectsOldCallback() {
        player.change("vk-audio:5_7");
        assertTrue(controller.setEnabled(true, "vk-audio:5_7"));
        player.change("vk-audio:5_8");
        Session.save(app, "synthetic-new", "43");
        transport.calls.get(0).ok();
        tick();
        assertEquals(1, transport.calls.size());
        assertNull(AudioBroadcastController.current());
    }

    @Test public void clearStatusWithoutTrackRequiresExplicitConfirmation() {
        try (ActivityController<AppCompatActivity> host = Robolectric.buildActivity(AppCompatActivity.class).setup()) {
            assertTrue(AudioUi.canClearBroadcastStatus());
            AudioUi.showClearBroadcastStatus(host.get(), Session.generation());
            assertTrue(transport.calls.isEmpty());
            AlertDialog dialog = (AlertDialog) ShadowAlertDialog.getLatestDialog();
            dialog.getButton(DialogInterface.BUTTON_NEGATIVE).performClick();
            shadowOf(Looper.getMainLooper()).idle();
            assertTrue(transport.calls.isEmpty());
            AudioUi.showClearBroadcastStatus(host.get(), Session.generation());
            dialog = (AlertDialog) ShadowAlertDialog.getLatestDialog();
            dialog.getButton(DialogInterface.BUTTON_POSITIVE).performClick();
            shadowOf(Looper.getMainLooper()).idle();
            assertEquals(1, transport.calls.size());
            assertNull(transport.calls.get(0).audio);
            transport.calls.get(0).ok();
        }
    }

    @Test public void clearStatusDialogCannotActOnChangedSession() {
        try (ActivityController<AppCompatActivity> host = Robolectric.buildActivity(AppCompatActivity.class).setup()) {
            AudioUi.showClearBroadcastStatus(host.get(), Session.generation());
            AlertDialog dialog = (AlertDialog) ShadowAlertDialog.getLatestDialog();
            Session.save(app, "synthetic-new", "43");
            dialog.getButton(DialogInterface.BUTTON_POSITIVE).performClick();
            shadowOf(Looper.getMainLooper()).idle();
            assertTrue(transport.calls.isEmpty());
        }
    }

    @Test public void requiresRecognizableSuccessAndNeverTreatsEmptyOrWrongTargetAsSuccess() throws Exception {
        assertTrue(AudioBroadcastController.confirms(new JSONObject("{\"response\":[42]}"), 42));
        assertFalse(AudioBroadcastController.confirms(new JSONObject("{\"response\":[43]}"), 42));
        assertFalse(AudioBroadcastController.confirms(new JSONObject("{\"response\":0}"), 42));
        assertFalse(AudioBroadcastController.confirms(new JSONObject("{}"), 42));
    }

    private static void tick() { shadowOf(Looper.getMainLooper()).idleFor(Duration.ofSeconds(3)); }

    private static final class FakeTransport implements AudioBroadcastController.Transport {
        final List<Call> calls = new ArrayList<>();
        @Override public void send(String audio, long target, BooleanSupplier guard, VKApi.Callback callback) {
            calls.add(new Call(audio, target, guard, callback));
        }
    }
    private static final class Call {
        final String audio;
        final long target;
        final BooleanSupplier guard;
        final VKApi.Callback callback;
        Call(String audio, long target, BooleanSupplier guard, VKApi.Callback callback) {
            this.audio = audio; this.target = target; this.guard = guard; this.callback = callback;
        }
        void ok() {
            try { callback.success(new JSONObject().put("response", new org.json.JSONArray().put(target))); }
            catch (org.json.JSONException impossible) { throw new AssertionError(impossible); }
        }
    }
    private static final class FakePlayer {
        Player.Listener listener;
        MediaItem item;
        final Player player = (Player) Proxy.newProxyInstance(Player.class.getClassLoader(), new Class[]{Player.class},
                (proxy, method, args) -> {
                    switch (method.getName()) {
                        case "addListener": listener = (Player.Listener) args[0]; return null;
                        case "removeListener": if (listener == args[0]) listener = null; return null;
                        case "getCurrentMediaItem": return item;
                        default:
                            Class<?> type = method.getReturnType();
                            if (type == boolean.class) return false;
                            if (type == int.class) return 0;
                            if (type == long.class) return 0L;
                            return null;
                    }
                });
        void change(String id) {
            item = new MediaItem.Builder().setMediaId(id).build();
            if (listener != null) listener.onMediaItemTransition(item, Player.MEDIA_ITEM_TRANSITION_REASON_AUTO);
        }
    }
}
