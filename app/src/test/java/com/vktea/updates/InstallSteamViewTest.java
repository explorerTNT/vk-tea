package com.vktea.updates;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;
import static org.robolectric.Shadows.shadowOf;

import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.os.Looper;
import android.view.View;

import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.annotation.Config;
import org.robolectric.annotation.GraphicsMode;
import org.robolectric.annotation.LooperMode;
import org.robolectric.shadows.ShadowSystemClock;

import java.time.Duration;

/** Пар у заварника движется по часам и зациклен. */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 28)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@LooperMode(LooperMode.Mode.PAUSED)
public class InstallSteamViewTest {
    private InstallSteamView view() {
        InstallSteamView view = new InstallSteamView(RuntimeEnvironment.application, null);
        view.measure(View.MeasureSpec.makeMeasureSpec(360, View.MeasureSpec.EXACTLY),
                View.MeasureSpec.makeMeasureSpec(280, View.MeasureSpec.EXACTLY));
        view.layout(0, 0, 360, 280);
        return view;
    }

    @Test public void steamRestsUntilStartedAndStopsOnRequest() {
        InstallSteamView view = view();
        assertFalse(view.isRunning());
        assertEquals(0f, view.phase(), 0.001f);
        view.start();
        assertTrue(view.isRunning());
        shadowOf(Looper.getMainLooper()).idle();
        view.stop();
        assertFalse(view.isRunning());
        assertEquals(0f, view.phase(), 0.001f);
    }

    @Test public void steamFollowsTheClockAndLoops() {
        InstallSteamView view = view();
        view.start();
        assertEquals(0f, view.phase(), 0.02f);
        ShadowSystemClock.advanceBy(Duration.ofMillis(InstallSteamView.PERIOD_MILLIS / 2));
        assertEquals(0.5f, view.phase(), 0.02f);
        ShadowSystemClock.advanceBy(Duration.ofMillis(InstallSteamView.PERIOD_MILLIS / 2 + 10));
        assertEquals(0f, view.phase(), 0.05f);
        view.stop();
    }

    @Test public void theTeapotAndTheSteamArePainted() {
        InstallSteamView view = view();
        Bitmap bitmap = Bitmap.createBitmap(360, 280, Bitmap.Config.ARGB_8888);
        view.drawFrame(new Canvas(bitmap), 0.25f);
        // Корпус заварника: непрозрачный белый.
        int body = bitmap.getPixel(180, 170);
        assertEquals(255, (body >>> 24) & 255);
        assertEquals(0xFFFFFFFF, body);
        // Над крышкой есть пар: хотя бы один светлый непрозрачный пиксель.
        boolean steam = false;
        for (int y = 20; y < 90 && !steam; y++) {
            for (int x = 130; x < 230; x++) {
                int pixel = bitmap.getPixel(x, y);
                if (((pixel >>> 24) & 255) > 40) { steam = true; break; }
            }
        }
        assertTrue("steam pixels", steam);
        bitmap.recycle();
    }
}
