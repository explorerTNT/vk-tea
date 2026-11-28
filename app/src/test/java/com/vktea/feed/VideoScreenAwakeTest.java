package com.vktea.feed;

import static org.junit.Assert.*;

import android.view.View;
import androidx.media3.common.Player;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.annotation.Config;

import java.lang.reflect.Proxy;

@RunWith(RobolectricTestRunner.class)
@Config(sdk = 28)
public class VideoScreenAwakeTest {
    @Test public void keepsDisplayOnOnlyForForegroundPlaybackOrRequestedBuffering() {
        View view = new View(RuntimeEnvironment.getApplication());
        FakePlayer fake = new FakePlayer();
        VideoScreenAwake awake = new VideoScreenAwake(view, fake.player);
        assertFalse(view.getKeepScreenOn());

        fake.state = Player.STATE_BUFFERING;
        fake.playWhenReady = true;
        fake.notifyState();
        assertFalse(view.getKeepScreenOn()); // Activity not started yet.
        awake.start();
        assertTrue(view.getKeepScreenOn());

        fake.playWhenReady = false;
        fake.listener.onPlayWhenReadyChanged(false, Player.PLAY_WHEN_READY_CHANGE_REASON_USER_REQUEST);
        assertFalse(view.getKeepScreenOn());

        fake.state = Player.STATE_READY;
        fake.playWhenReady = true;
        fake.playing = true;
        fake.listener.onIsPlayingChanged(true);
        assertTrue(view.getKeepScreenOn());

        fake.playing = false;
        fake.state = Player.STATE_ENDED;
        fake.notifyState();
        assertFalse(view.getKeepScreenOn());
        awake.close();
    }

    @Test public void backgroundAndCloseReleaseFlagAndIgnoreLateCallbacks() {
        View view = new View(RuntimeEnvironment.getApplication());
        FakePlayer fake = new FakePlayer();
        VideoScreenAwake awake = new VideoScreenAwake(view, fake.player);
        fake.state = Player.STATE_READY;
        fake.playing = true;
        awake.start();
        assertTrue(view.getKeepScreenOn());

        awake.stop();
        assertFalse(view.getKeepScreenOn());
        fake.listener.onIsPlayingChanged(true);
        assertFalse(view.getKeepScreenOn());
        awake.start();
        assertTrue(view.getKeepScreenOn());
        Player.Listener old = fake.listener;
        awake.close();
        assertFalse(view.getKeepScreenOn());
        assertNull(fake.listener);
        old.onIsPlayingChanged(true);
        awake.start();
        assertFalse(view.getKeepScreenOn());
    }

    private static final class FakePlayer {
        Player.Listener listener;
        boolean playing;
        boolean playWhenReady;
        int state = Player.STATE_IDLE;
        final Player player = (Player) Proxy.newProxyInstance(Player.class.getClassLoader(), new Class[]{Player.class},
                (proxy, method, args) -> {
                    switch (method.getName()) {
                        case "addListener": listener = (Player.Listener) args[0]; return null;
                        case "removeListener": if (listener == args[0]) listener = null; return null;
                        case "isPlaying": return playing;
                        case "getPlayWhenReady": return playWhenReady;
                        case "getPlaybackState": return state;
                        default:
                            Class<?> type = method.getReturnType();
                            if (type == boolean.class) return false;
                            if (type == int.class) return 0;
                            if (type == long.class) return 0L;
                            return null;
                    }
                });
        void notifyState() { listener.onPlaybackStateChanged(state); }
    }
}
