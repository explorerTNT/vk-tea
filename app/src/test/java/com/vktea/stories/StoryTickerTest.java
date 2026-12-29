package com.vktea.stories;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;
import static org.robolectric.Shadows.shadowOf;

import android.os.Handler;
import android.os.Looper;

import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;
import org.robolectric.annotation.LooperMode;

import java.time.Duration;

/** Часы истории: снимок идёт положенное время, пауза замораживает, видео сообщает прогресс само. */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 28)
@LooperMode(LooperMode.Mode.PAUSED)
public class StoryTickerTest {
    private static final class Recording implements StoryTicker.Host {
        float last;
        int finished;
        @Override public void onProgress(float fraction) { last = fraction; }
        @Override public void onFinished() { finished++; }
    }

    private final Recording host = new Recording();
    private final StoryTicker ticker = new StoryTicker(new Handler(Looper.getMainLooper()), host);

    private void pass(long millis) {
        shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(millis));
    }

    @Test public void aStoryRunsForItsWholeDuration() {
        ticker.start(1000);
        pass(500);
        assertEquals(0, host.finished);
        assertTrue("halfway, was " + host.last, host.last >= 0.45f && host.last <= 0.6f);
        pass(600);
        assertEquals(1, host.finished);
        assertEquals(1f, host.last, 0.0001f);
        // Законченные часы не тикают дальше.
        pass(2000);
        assertEquals(1, host.finished);
    }

    @Test public void holdingPausesAndReleasingContinues() {
        ticker.start(1000);
        pass(400);
        ticker.pause();
        float held = host.last;
        pass(3000);
        assertEquals(0, host.finished);
        assertEquals(held, host.last, 0.0001f);
        ticker.resume();
        pass(300);
        assertEquals(0, host.finished);
        pass(400);
        assertEquals(1, host.finished);
    }

    @Test public void startingAgainResetsTheClock() {
        ticker.start(1000);
        pass(700);
        ticker.start(1000);
        assertEquals(0f, ticker.fraction(), 0.0001f);
        pass(1100);
        assertEquals(1, host.finished);
    }

    @Test public void videoProgressComesFromOutsideAndNeverEndsTheStoryByItself() {
        ticker.externally(2500, 5000);
        assertEquals(0.5f, host.last, 0.0001f);
        pass(500);
        assertEquals(0, host.finished);
        ticker.externally(9000, 5000);
        assertEquals(1f, host.last, 0.0001f);
        assertEquals(0, host.finished);
    }
}
