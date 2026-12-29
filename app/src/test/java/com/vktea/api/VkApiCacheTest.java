package com.vktea.api;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;
import static org.robolectric.Shadows.shadowOf;

import android.os.Looper;

import com.vktea.auth.Session;

import org.json.JSONObject;
import org.junit.After;
import org.junit.Before;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.annotation.Config;
import org.robolectric.annotation.LooperMode;

import java.io.File;
import java.time.Clock;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;

import okhttp3.MediaType;
import okhttp3.OkHttpClient;
import okhttp3.Protocol;
import okhttp3.ResponseBody;

/** Ответы на чтение переживают пересоздание экрана: второй запрос не выходит в сеть. */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 28)
@LooperMode(LooperMode.Mode.PAUSED)
public class VkApiCacheTest {
    @Rule public TemporaryFolder folder = new TemporaryFolder();

    private OkHttpClient realClient;
    private ApiCache realCache;
    private final AtomicInteger network = new AtomicInteger();
    private final AtomicReference<String> body = new AtomicReference<>("{\"response\":[1]}");
    private ApiCacheTest.MutableClock clock;

    @Before public void swapTransport() throws Exception {
        realClient = VKApi.CLIENT;
        realCache = VKApi.CACHE;
        Session.clear(RuntimeEnvironment.application);
        Session.save(RuntimeEnvironment.application, "token", "42");
        clock = new ApiCacheTest.MutableClock();
        File dir = folder.newFolder("api_cache");
        VKApi.CACHE = ApiCache.open(dir, clock);
        VKApi.CLIENT = new OkHttpClient.Builder().protocols(java.util.Collections.singletonList(Protocol.HTTP_1_1))
                .addInterceptor(chain -> {
                    network.incrementAndGet();
                    return new okhttp3.Response.Builder().request(chain.request()).protocol(Protocol.HTTP_1_1)
                            .code(200).message("OK")
                            .body(ResponseBody.create(body.get(), MediaType.get("application/json"))).build();
                }).build();
    }

    @After public void restoreTransport() {
        VKApi.CLIENT = realClient;
        VKApi.CACHE = realCache;
        Session.clear(RuntimeEnvironment.application);
    }

    @Test public void aFreshAnswerIsReusedWithoutTheNetwork() throws Exception {
        JSONObject first = read("users.get", "user_ids=7");
        JSONObject second = read("users.get", "user_ids=7");
        assertEquals(1, first.getJSONArray("response").getInt(0));
        assertEquals(1, second.getJSONArray("response").getInt(0));
        assertEquals(1, network.get());
    }

    @Test public void anotherAccountOrOtherParamsGoToTheNetwork() throws Exception {
        read("users.get", "user_ids=7");
        read("users.get", "user_ids=8");
        assertEquals(2, network.get());
        Session.save(RuntimeEnvironment.application, "token", "43");
        read("users.get", "user_ids=7");
        assertEquals(3, network.get());
    }

    @Test public void methodsOutsideTheListAreNeverKept() throws Exception {
        read("likes.add", "type=post&owner_id=1&item_id=1");
        read("likes.add", "type=post&owner_id=1&item_id=1");
        assertEquals(2, network.get());
    }

    @Test public void anAnswerEchoingTheTokenIsNotKept() throws Exception {
        body.set("{\"response\":\"access_token=token\"}");
        read("users.get", "user_ids=7");
        read("users.get", "user_ids=7");
        assertEquals(2, network.get());
    }

    @Test public void anExpiredAnswerIsRequestedAgain() throws Exception {
        read("users.get", "user_ids=7");
        clock.now += ApiCache.ttl("users.get") * 1000L + 1;
        read("users.get", "user_ids=7");
        assertEquals(2, network.get());
    }

    @Test public void clearingDropsEveryKeptAnswer() throws Exception {
        read("users.get", "user_ids=7");
        VKApi.CACHE.clear();
        read("users.get", "user_ids=7");
        assertEquals(2, network.get());
    }

    @Test public void clearCacheEmptiesTheFolderOnDisk() throws Exception {
        read("users.get", "user_ids=7");
        File dir = folder.getRoot();
        assertTrue(count(dir) > 0);
        VKApi.clearCache(RuntimeEnvironment.application);
        Thread.sleep(300);
        assertEquals(0, count(dir));
    }

    private static int count(File dir) {
        File[] files = dir.listFiles();
        int total = 0;
        if (files != null) for (File file : files) total += file.isDirectory() ? count(file) : 1;
        return total;
    }

    private JSONObject read(String method, String params) throws Exception {
        CountDownLatch done = new CountDownLatch(1);
        AtomicReference<JSONObject> answer = new AtomicReference<>();
        AtomicReference<Exception> failure = new AtomicReference<>();
        VKApi.get(RuntimeEnvironment.application, method, params, new VKApi.Callback() {
            @Override public void success(JSONObject response) { answer.set(response); done.countDown(); }
            @Override public void error(Exception e) { failure.set(e); done.countDown(); }
        });
        // Ответ приходит из рабочего потока и выставляется на главный: прокручиваем его, пока ждём.
        long deadline = System.currentTimeMillis() + 5_000;
        while (done.getCount() > 0 && System.currentTimeMillis() < deadline) {
            shadowOf(Looper.getMainLooper()).idle();
            Thread.sleep(10);
        }
        assertTrue("no answer", done.getCount() == 0);
        shadowOf(Looper.getMainLooper()).idle();
        if (failure.get() != null) throw failure.get();
        return answer.get();
    }
}
