package com.vktea.msg;

import static org.junit.Assert.*;

import com.vktea.auth.Session;

import org.json.JSONObject;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.annotation.Config;

import java.io.IOException;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;

import okhttp3.HttpUrl;
import okhttp3.MediaType;
import okhttp3.OkHttpClient;
import okhttp3.Protocol;
import okhttp3.Request;
import okhttp3.Response;
import okhttp3.ResponseBody;

@RunWith(RobolectricTestRunner.class)
@Config(sdk = 28)
public class MessageNotificationTransportTest {
    @Test public void fetchOnlyReadsConversationsWithBoundedParameters() throws Exception {
        AtomicReference<Request> captured = new AtomicReference<>();
        OkHttpClient client = new OkHttpClient.Builder().addInterceptor(chain -> {
            captured.set(chain.request());
            return new Response.Builder().request(chain.request()).protocol(Protocol.HTTP_1_1).code(200).message("Synthetic")
                    .body(ResponseBody.create(MediaType.get("application/json"), "{\"response\":{\"count\":0,\"items\":[]}}")).build();
        }).build();
        Session.save(RuntimeEnvironment.getApplication(), "synthetic-token", "91", "synthetic-secret");
        CountDownLatch done = new CountDownLatch(1);
        AtomicInteger success = new AtomicInteger();
        MessageNotificationTransport transport = new MessageNotificationTransport(client, HttpUrl.get("https://synthetic.invalid/"));
        transport.fetch(Session.snapshot(RuntimeEnvironment.getApplication()), new MessageNotificationTransport.Result() {
            @Override public void success(JSONObject root) { success.incrementAndGet(); done.countDown(); }
            @Override public void failure() { done.countDown(); }
        });
        assertTrue(done.await(5, TimeUnit.SECONDS));
        assertEquals(1, success.get());
        Request request = captured.get();
        assertEquals("GET", request.method());
        assertEquals("/method/messages.getConversations", request.url().encodedPath());
        assertEquals("100", request.url().queryParameter("count"));
        assertEquals("0", request.url().queryParameter("extended"));
        assertNotNull(request.url().queryParameter("sig"));
    }

    @Test public void failedReadDoesNotRetryOrReturnPrivateException() throws Exception {
        AtomicInteger attempts = new AtomicInteger();
        OkHttpClient client = new OkHttpClient.Builder().addInterceptor(chain -> {
            attempts.incrementAndGet(); throw new IOException("synthetic private content");
        }).build();
        Session.save(RuntimeEnvironment.getApplication(), "synthetic-token", "91", "");
        CountDownLatch done = new CountDownLatch(1);
        AtomicInteger failures = new AtomicInteger();
        new MessageNotificationTransport(client, HttpUrl.get("https://synthetic.invalid/"))
                .fetch(Session.snapshot(RuntimeEnvironment.getApplication()), new MessageNotificationTransport.Result() {
                    @Override public void success(JSONObject root) { done.countDown(); }
                    @Override public void failure() { failures.incrementAndGet(); done.countDown(); }
                });
        assertTrue(done.await(5, TimeUnit.SECONDS));
        assertEquals(1, failures.get()); assertEquals(1, attempts.get());
    }
}
