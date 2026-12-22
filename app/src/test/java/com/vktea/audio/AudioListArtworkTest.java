package com.vktea.audio;

import static org.junit.Assert.*;
import static org.robolectric.Shadows.shadowOf;

import android.content.Context;
import android.os.Looper;
import androidx.media3.common.MediaItem;
import com.vktea.auth.Session;
import java.util.ArrayList;
import java.util.Base64;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.annotation.Config;
import org.robolectric.annotation.LooperMode;
import org.robolectric.util.ReflectionHelpers;
import okhttp3.CookieJar;
import okhttp3.MediaType;
import okhttp3.OkHttpClient;
import okhttp3.Protocol;
import okhttp3.Response;
import okhttp3.ResponseBody;

@RunWith(RobolectricTestRunner.class)
@Config(sdk = 28)
@LooperMode(LooperMode.Mode.PAUSED)
public class AudioListArtworkTest {
    private static final String ONE = "vk-audio:42_1", TWO = "vk-audio:42_2";
    private static final String COVER = "https://sun9.userapi.com/synthetic-cover.png";
    private static final byte[] PNG = Base64.getDecoder().decode(
            "iVBORw0KGgoAAAANSUhEUgAAAAIAAAACCAYAAABytg0kAAAAFUlEQVR4nGNcEHDiPwMDAwMTiABhACmAAruNUGW0AAAAAElFTkSuQmCC");
    private final AtomicInteger calls = new AtomicInteger(), credentials = new AtomicInteger();
    private final CountDownLatch entered = new CountDownLatch(1), release = new CountDownLatch(1);
    private Context app;

    @Before public void setup() {
        app = RuntimeEnvironment.getApplication();
        Session.clear(app);
        shadowOf(Looper.getMainLooper()).idle();
        Session.save(app, "synthetic-token", "1");
        shadowOf(Looper.getMainLooper()).idle();
        AudioListArtwork.setClientForTests(new OkHttpClient.Builder().addInterceptor(chain -> {
            calls.incrementAndGet();
            if (chain.request().header("Authorization") != null || chain.request().header("Cookie") != null)
                credentials.incrementAndGet();
            entered.countDown();
            try { if (!release.await(5, TimeUnit.SECONDS)) throw new java.io.IOException(); }
            catch (InterruptedException stopped) { Thread.currentThread().interrupt(); throw new java.io.IOException(); }
            return new Response.Builder().request(chain.request()).protocol(Protocol.HTTP_1_1)
                    .code(200).message("OK").body(ResponseBody.create(PNG, MediaType.parse("image/png"))).build();
        }).build());
    }

    @After public void cleanup() {
        release.countDown();
        AudioListArtwork.setClientForTests(null);
        Session.clear(app);
        shadowOf(Looper.getMainLooper()).idle();
    }

    @Test public void albumCoverIsFetchedOnceForSeveralTracksWithoutVkCredentials() throws Exception {
        long session = Session.generation();
        assertTrue(AudioArtworkSources.remember(ONE, COVER, session));
        assertTrue(AudioArtworkSources.remember(TWO, COVER, session));
        AtomicInteger delivered = new AtomicInteger();
        AudioListArtwork.request(ONE, bytes -> { assertArrayEquals(PNG, bytes); delivered.incrementAndGet(); });
        assertTrue(entered.await(3, TimeUnit.SECONDS));
        AudioListArtwork.request(TWO, bytes -> { assertArrayEquals(PNG, bytes); delivered.incrementAndGet(); });
        release.countDown();
        awaitDelivery(delivered, 2);
        assertEquals(1, calls.get());
        assertEquals(0, credentials.get());
        AudioListArtwork.request(ONE, bytes -> delivered.incrementAndGet());
        assertEquals(3, delivered.get());
        assertEquals(1, calls.get());
    }

    @Test public void productionImageClientDoesNotFollowRedirectsOrUseCookies() {
        OkHttpClient production = ReflectionHelpers.getStaticField(AudioListArtwork.class, "DEFAULT_HTTP");
        assertFalse(production.followRedirects());
        assertFalse(production.followSslRedirects());
        assertFalse(production.retryOnConnectionFailure());
        assertSame(CookieJar.NO_COOKIES, production.cookieJar());
    }

    @Test public void prefetchQueuesAnEntireTwoHundredTrackPage() throws Exception {
        List<MediaItem> page = new ArrayList<>();
        long session = Session.generation();
        for (int i = 1; i <= 200; i++) {
            String id = "vk-audio:42_" + i;
            assertTrue(AudioArtworkSources.remember(id,
                    "https://sun9.userapi.com/synthetic-cover-" + i + ".png", session));
            page.add(new MediaItem.Builder().setMediaId(id).build());
        }
        AudioListArtwork.prefetch(page);
        assertTrue(entered.await(3, TimeUnit.SECONDS));
        Object lock = ReflectionHelpers.getStaticField(AudioListArtwork.class, "LOCK");
        synchronized (lock) {
            Map<?, ?> active = ReflectionHelpers.getStaticField(AudioListArtwork.class, "ACTIVE");
            assertEquals(200, active.size());
        }
        assertTrue(calls.get() <= 3);
    }

    @Test public void sessionChangeCancelsOldThumbnailAndNeverDeliversIt() throws Exception {
        long old = Session.generation();
        assertTrue(AudioArtworkSources.remember(ONE, COVER, old));
        AtomicInteger delivered = new AtomicInteger();
        AudioListArtwork.request(ONE, ignored -> delivered.incrementAndGet());
        assertTrue(entered.await(3, TimeUnit.SECONDS));
        Session.save(app, "other-synthetic-token", "2");
        release.countDown();
        long deadline = System.nanoTime() + TimeUnit.MILLISECONDS.toNanos(300);
        while (System.nanoTime() < deadline) {
            shadowOf(Looper.getMainLooper()).idle();
            Thread.sleep(10);
        }
        assertEquals(0, delivered.get());
        assertNull(AudioArtworkSources.get(ONE));
        assertFalse(AudioArtworkSources.remember(ONE, COVER, old));
    }

    private static void awaitDelivery(AtomicInteger delivered, int count) throws Exception {
        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(5);
        while (delivered.get() < count && System.nanoTime() < deadline) {
            shadowOf(Looper.getMainLooper()).idle();
            Thread.sleep(10);
        }
        shadowOf(Looper.getMainLooper()).idle();
        assertEquals(count, delivered.get());
    }
}
