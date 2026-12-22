package com.vktea.share;

import static org.junit.Assert.*;
import static org.robolectric.Shadows.shadowOf;

import android.content.Context;
import android.os.Looper;

import org.junit.After;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.annotation.Config;
import org.robolectric.annotation.LooperMode;

import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.util.Arrays;
import java.util.Collections;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;

import okhttp3.FormBody;
import okhttp3.HttpUrl;
import okhttp3.Interceptor;
import okhttp3.MediaType;
import okhttp3.OkHttpClient;
import okhttp3.Protocol;
import okhttp3.Response;
import okhttp3.ResponseBody;

/** Synthetic transport only: no requests leave the process. */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 28)
@LooperMode(LooperMode.Mode.PAUSED)
public class ExternalShareSenderTest {
    private final Context context = RuntimeEnvironment.getApplication();
    private final AtomicReference<ExternalShareSender.Credentials> session = new AtomicReference<>(
            new ExternalShareSender.Credentials("synthetic", "secret", "123", 1));
    private ExternalShareSender sender;

    @After public void close() { if (sender != null) sender.close(); }

    @Test public void blocksAnUntrustedUploadUrlWithoutSendingToIt() throws Exception {
        AtomicInteger requests = new AtomicInteger();
        create(chain -> { requests.incrementAndGet(); return response(chain, "{\"response\":{\"upload_url\":\"https://evil.invalid/upload\"}}"); });
        AtomicReference<ExternalShareSender.Result> result = new AtomicReference<>();
        assertTrue(sender.send(ExternalShareSender.Destination.DIALOG, 12, "", Collections.singletonList(photo()), result::set));
        await(result);
        assertEquals(ExternalShareSender.Result.FAILED, result.get());
        assertEquals(1, requests.get());
    }

    @Test public void sessionChangeStopsChainBeforeNextRequest() throws Exception {
        AtomicInteger requests = new AtomicInteger();
        create(chain -> {
            requests.incrementAndGet();
            session.set(new ExternalShareSender.Credentials("other", "secret", "456", 2));
            return response(chain, "{\"response\":{\"upload_url\":\"https://vk.com/upload\"}}");
        });
        AtomicReference<ExternalShareSender.Result> result = new AtomicReference<>();
        assertTrue(sender.send(ExternalShareSender.Destination.DIALOG, 12, "", Collections.singletonList(photo()), result::set));
        await(result);
        assertEquals(ExternalShareSender.Result.SESSION_CHANGED, result.get());
        assertEquals(1, requests.get());
    }

    @Test public void uncertainFinalRequestIsNeverRetriedAndIsReportedAsUnknown() throws Exception {
        AtomicInteger requests = new AtomicInteger();
        create(chain -> { requests.incrementAndGet(); throw new IOException("synthetic disconnect"); });
        AtomicReference<ExternalShareSender.Result> result = new AtomicReference<>();
        assertTrue(sender.send(ExternalShareSender.Destination.OWN_WALL, 0, "synthetic text", Collections.emptyList(), result::set));
        await(result);
        assertEquals(ExternalShareSender.Result.UNKNOWN, result.get());
        assertEquals(1, requests.get());
    }

    @Test public void sendsAllImagesInOneMessageAndVerifiesPositiveId() throws Exception {
        AtomicInteger finalRequests = new AtomicInteger(), saves = new AtomicInteger();
        create(chain -> {
            String path = chain.request().url().encodedPath();
            if (path.endsWith("getMessagesUploadServer")) return response(chain, "{\"response\":{\"upload_url\":\"https://vk.com/upload\"}}");
            if (path.equals("/upload")) return response(chain, "{\"server\":1,\"photo\":\"p\",\"hash\":\"h\"}");
            if (path.endsWith("saveMessagesPhoto")) return response(chain, "{\"response\":[{\"owner_id\":12,\"id\":" + saves.incrementAndGet() + "}]}");
            if (path.endsWith("messages.send")) {
                finalRequests.incrementAndGet();
                FormBody form = (FormBody) chain.request().body();
                assertEquals("photo12_1,photo12_2", field(form, "attachment"));
                assertEquals("hello", field(form, "message"));
                assertNotNull(field(form, "random_id"));
                return response(chain, "{\"response\":52}");
            }
            throw new AssertionError(path);
        });
        AtomicReference<ExternalShareSender.Result> result = new AtomicReference<>();
        assertTrue(sender.send(ExternalShareSender.Destination.DIALOG, 12, "hello", Arrays.asList(photo(), photo()), result::set));
        await(result);
        assertEquals(ExternalShareSender.Result.SUCCESS, result.get());
        assertEquals(1, finalRequests.get());
    }

    @Test public void postsAllImagesTogetherOnTheSelectedCommunityWall() throws Exception {
        AtomicInteger finalRequests = new AtomicInteger(), saves = new AtomicInteger();
        create(chain -> {
            String path = chain.request().url().encodedPath();
            if (path.endsWith("getWallUploadServer")) {
                assertEquals("41", field((FormBody) chain.request().body(), "group_id"));
                return response(chain, "{\"response\":{\"upload_url\":\"https://vk.com/upload\"}}");
            }
            if (path.equals("/upload")) return response(chain, "{\"server\":1,\"photo\":\"p\",\"hash\":\"h\"}");
            if (path.endsWith("saveWallPhoto")) {
                assertEquals("41", field((FormBody) chain.request().body(), "group_id"));
                return response(chain, "{\"response\":[{\"owner_id\":-41,\"id\":" + saves.incrementAndGet() + "}]}");
            }
            if (path.endsWith("wall.post")) {
                finalRequests.incrementAndGet();
                FormBody form = (FormBody) chain.request().body();
                assertEquals("-41", field(form, "owner_id"));
                assertEquals("photo-41_1,photo-41_2", field(form, "attachments"));
                assertEquals("hello", field(form, "message"));
                return response(chain, "{\"response\":{\"post_id\":52}}");
            }
            throw new AssertionError(path);
        });
        AtomicReference<ExternalShareSender.Result> result = new AtomicReference<>();
        assertTrue(sender.send(ExternalShareSender.Destination.COMMUNITY, 41, "hello", Arrays.asList(photo(), photo()), result::set));
        await(result);
        assertEquals(ExternalShareSender.Result.SUCCESS, result.get());
        assertEquals(2, saves.get());
        assertEquals(1, finalRequests.get());
    }

    @Test public void wallErrorAndMissingPostIdNeverReportSuccessOrRetry() throws Exception {
        AtomicInteger requests = new AtomicInteger();
        create(chain -> response(chain, requests.incrementAndGet() == 1
                ? "{\"error\":{\"error_code\":15}}" : "{\"response\":{}}"));
        AtomicReference<ExternalShareSender.Result> result = new AtomicReference<>();
        assertTrue(sender.send(ExternalShareSender.Destination.COMMUNITY, 41, "first", Collections.emptyList(), result::set));
        await(result);
        assertEquals(ExternalShareSender.Result.FAILED, result.get());
        assertEquals(1, requests.get());
        result.set(null);
        assertTrue(sender.send(ExternalShareSender.Destination.COMMUNITY, 41, "second", Collections.emptyList(), result::set));
        await(result);
        assertEquals(ExternalShareSender.Result.UNKNOWN, result.get());
        assertEquals(2, requests.get());
    }

    @Test public void malformedOrContradictoryErrorDoesNotPretendRejectionWasConfirmed() throws Exception {
        AtomicInteger requests = new AtomicInteger();
        create(chain -> response(chain, requests.incrementAndGet() == 1
                ? "{\"error\":null}" : "{\"error\":{\"error_code\":15},\"response\":{\"post_id\":52}}"));
        AtomicReference<ExternalShareSender.Result> result = new AtomicReference<>();
        assertTrue(sender.send(ExternalShareSender.Destination.OWN_WALL, 0, "first", Collections.emptyList(), result::set));
        await(result);
        assertEquals(ExternalShareSender.Result.UNKNOWN, result.get());
        result.set(null);
        assertTrue(sender.send(ExternalShareSender.Destination.OWN_WALL, 0, "second", Collections.emptyList(), result::set));
        await(result);
        assertEquals(ExternalShareSender.Result.UNKNOWN, result.get());
        assertEquals(2, requests.get());
    }

    private void create(Interceptor interceptor) {
        OkHttpClient client = new OkHttpClient.Builder().addInterceptor(interceptor).build();
        sender = new ExternalShareSender(context, client, HttpUrl.get("https://api.vk.com/"), session::get);
    }
    private File photo() throws Exception {
        File file = File.createTempFile("synthetic-image", ".jpg", context.getCacheDir());
        try (FileOutputStream out = new FileOutputStream(file)) { out.write(new byte[]{(byte) 0xff, (byte) 0xd8, (byte) 0xff, 1}); }
        file.deleteOnExit(); return file;
    }
    private static Response response(Interceptor.Chain chain, String json) {
        return new Response.Builder().request(chain.request()).protocol(Protocol.HTTP_1_1).code(200).message("OK")
                .body(ResponseBody.create(json, MediaType.parse("application/json"))).build();
    }
    private static String field(FormBody form, String name) {
        for (int i = 0; i < form.size(); i++) if (name.equals(form.name(i))) return form.value(i);
        return null;
    }
    private static void await(AtomicReference<?> result) throws Exception {
        long deadline = System.currentTimeMillis() + 5000;
        while (result.get() == null && System.currentTimeMillis() < deadline) {
            shadowOf(Looper.getMainLooper()).idle(); Thread.sleep(10);
        }
        shadowOf(Looper.getMainLooper()).idle();
        assertNotNull("No callback", result.get());
    }
}
