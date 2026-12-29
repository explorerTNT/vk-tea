package com.vktea.msg.info;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;
import static org.robolectric.Shadows.shadowOf;

import android.os.Looper;

import com.vktea.msg.ChatMessage;
import com.vktea.msg.info.ChatInfoError.Kind;
import com.vktea.msg.info.ChatInfoModels.ChatInfo;
import com.vktea.msg.info.ChatInfoModels.Material;
import com.vktea.msg.info.ChatInfoModels.Members;
import com.vktea.msg.info.ChatInfoModels.Page;

import org.junit.After;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;
import org.robolectric.annotation.LooperMode;

import java.io.IOException;
import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.time.Duration;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.BooleanSupplier;

import okhttp3.HttpUrl;
import okhttp3.Interceptor;
import okhttp3.MediaType;
import okhttp3.OkHttpClient;
import okhttp3.Protocol;
import okhttp3.Request;
import okhttp3.Response;
import okhttp3.ResponseBody;

/** Interceptors supply every byte in memory. No real VK endpoint, socket or account is accessed. */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 28)
@LooperMode(LooperMode.Mode.PAUSED)
public class VkChatInfoRepositoryTest {
    private final AtomicReference<VkChatInfoRepository.Snapshot> session = new AtomicReference<>(
            new VkChatInfoRepository.Snapshot("synthetic-token", "synthetic-secret", "9"));
    private final AtomicInteger calls = new AtomicInteger();
    private final List<Request> requests = new CopyOnWriteArrayList<>();
    private VkChatInfoRepository repository;

    @After public void close() {
        if (repository != null) repository.close();
        shadowOf(Looper.getMainLooper()).idle();
    }

    @Test public void infoIsASignedReadDeliveredOnTheMainThread() throws Exception {
        create(chain -> response(chain, 200, "{\"response\":{\"items\":[{\"peer\":{\"id\":2000000001},"
                + "\"chat_settings\":{\"title\":\"Synthetic\",\"is_owned\":true,\"state\":\"in\"}}]}}"));
        Result<ChatInfo> result = new Result<>();
        repository.info(2000000001L, result);
        await(() -> result.callbacks == 1);
        Request request = requests.get(0);
        assertEquals("GET", request.method());
        assertEquals("/method/messages.getConversationsById", request.url().encodedPath());
        assertEquals("2000000001", request.url().queryParameter("peer_ids"));
        assertEquals("1", request.url().queryParameter("extended"));
        assertEquals("5.131", request.url().queryParameter("v"));
        assertEquals("synthetic-token", request.url().queryParameter("access_token"));
        assertEquals(signature(request.url().encodedPath().substring("/method/".length()), null, request), request.url().queryParameter("sig"));
        assertTrue(result.main);
        assertNull(result.error);
        assertEquals("Synthetic", result.value.title);
        assertTrue(result.value.owner);
    }

    @Test public void membersFollowEveryPageAndPutTheCreatorFirst() throws Exception {
        create(chain -> "0".equals(chain.request().url().queryParameter("offset"))
                ? response(chain, 200, "{\"response\":{\"count\":3,\"items\":[{\"member_id\":9},{\"member_id\":5,\"is_admin\":1}],"
                + "\"profiles\":[{\"id\":9,\"first_name\":\"Me\"},{\"id\":5,\"first_name\":\"Ann\"}]}}")
                : response(chain, 200, "{\"response\":{\"count\":3,\"items\":[{\"member_id\":7,\"invited_by\":5}],"
                + "\"profiles\":[{\"id\":7,\"first_name\":\"Bob\"}]}}"));
        Result<Members> result = new Result<>();
        repository.members(2000000001L, result);
        await(() -> result.callbacks == 1);
        assertEquals(2, calls.get());
        // Базовая версия 5.131 отказывает extended, count и offset: участники читаются более новой версией API.
        assertEquals("5.154", requests.get(0).url().queryParameter("v"));
        assertEquals("1000", requests.get(0).url().queryParameter("count"));
        assertEquals("0", requests.get(0).url().queryParameter("offset"));
        assertNull(requests.get(0).url().queryParameter("sort"));
        assertEquals("2000000001", requests.get(0).url().queryParameter("peer_id"));
        // Offset follows the raw page size, not the deduplicated list.
        assertEquals("2", requests.get(1).url().queryParameter("offset"));
        assertNull(result.error);
        assertFalse(result.value.truncated);
        assertEquals(3, result.value.items.size());
        assertEquals(9L, result.value.items.get(0).id);
        assertTrue(result.value.items.get(0).owner);
        assertEquals("Me", result.value.items.get(0).name);
        assertEquals(5L, result.value.items.get(1).id);
        assertEquals(7L, result.value.items.get(2).id);
        assertEquals("Ann", result.value.inviter(result.value.items.get(2)).name);
    }

    @Test public void membersListCutShortIsMarkedTruncated() throws Exception {
        create(chain -> "0".equals(chain.request().url().queryParameter("offset"))
                ? response(chain, 200, "{\"response\":{\"count\":2500,\"items\":[{\"member_id\":3}]}}")
                : response(chain, 200, "{\"response\":{\"count\":2500,\"items\":[]}}"));
        Result<Members> result = new Result<>();
        repository.members(2000000001L, result);
        await(() -> result.callbacks == 1);
        assertEquals(2, calls.get());
        assertNull(result.error);
        assertTrue(result.value.truncated);
        assertEquals(1, result.value.items.size());
        assertEquals(2500, result.value.count);
    }

    @Test public void changesAreSingleSignedPostsWithoutRetries() throws Exception {
        create(chain -> response(chain, 200, "{\"response\":1}"));
        Result<Boolean> invite = new Result<>();
        repository.invite(2000000001L, 55, invite);
        await(() -> invite.callbacks == 1);
        Request request = requests.get(0);
        assertEquals("POST", request.method());
        LinkedHashMap<String, String> body = form(request);
        assertEquals("1", body.get("chat_id"));
        assertEquals("55", body.get("user_id"));
        assertEquals("5.131", body.get("v"));
        assertEquals("synthetic-token", body.get("access_token"));
        assertEquals(signature("messages.addChatUser", body, null), body.get("sig"));
        assertEquals(Boolean.TRUE, invite.value);

        Result<Boolean> admin = new Result<>();
        repository.setAdmin(2000000042L, 77, true, admin);
        await(() -> admin.callbacks == 1);
        body = form(requests.get(1));
        assertEquals("messages.setAdmin", requests.get(1).url().pathSegments().get(1));
        assertEquals("42", body.get("chat_id"));
        assertEquals("77", body.get("user_id"));
        assertEquals("1", body.get("is_admin"));
        assertEquals(signature("messages.setAdmin", body, null), body.get("sig"));

        Result<Boolean> kick = new Result<>();
        repository.remove(2000000001L, 66, kick);
        await(() -> kick.callbacks == 1);
        body = form(requests.get(2));
        assertEquals("messages.removeChatUser", requests.get(2).url().pathSegments().get(1));
        assertEquals("66", body.get("member_id"));

        Result<Boolean> leave = new Result<>();
        repository.remove(2000000001L, 9, leave);
        await(() -> leave.callbacks == 1);
        assertEquals("9", form(requests.get(3)).get("member_id"));

        Result<Boolean> rename = new Result<>();
        repository.rename(2000000001L, "New & title", rename);
        await(() -> rename.callbacks == 1);
        body = form(requests.get(4));
        assertEquals("messages.editChat", requests.get(4).url().pathSegments().get(1));
        assertEquals("New & title", body.get("title"));
        assertEquals(signature("messages.editChat", body, null), body.get("sig"));

        Result<Boolean> mute = new Result<>();
        repository.mute(2000000001L, false, -1, mute);
        await(() -> mute.callbacks == 1);
        body = form(requests.get(5));
        assertEquals("account.setSilenceMode", requests.get(5).url().pathSegments().get(1));
        assertEquals("2000000001", body.get("peer_id"));
        assertEquals("-1", body.get("time"));
        assertEquals("0", body.get("sound"));
        assertEquals(Boolean.TRUE, mute.value);
        shadowOf(Looper.getMainLooper()).idleFor(Duration.ofSeconds(2));
        assertEquals(6, calls.get());
    }

    @Test public void vkRefusalsKeepTheirCodeAndAreNotRepeated() throws Exception {
        create(chain -> response(chain, 200, "{\"error\":{\"error_code\":942,\"error_msg\":\"SYNTHETIC_PRIVATE\"}}"));
        Result<Boolean> refused = new Result<>();
        repository.setAdmin(2000000001L, 77, true, refused);
        await(() -> refused.callbacks == 1);
        assertNull(refused.value);
        assertEquals(Kind.ACCESS, refused.error.kind);
        assertEquals(942, refused.error.apiCode);
        assertFalse(refused.error.toString().contains("PRIVATE"));
        shadowOf(Looper.getMainLooper()).idleFor(Duration.ofSeconds(2));
        assertEquals(1, calls.get());

        create(chain -> response(chain, 200, "{\"response\":0}"));
        Result<Boolean> zero = new Result<>();
        repository.invite(2000000001L, 55, zero);
        await(() -> zero.callbacks == 1);
        assertEquals(Kind.API, zero.error.kind);
        assertNull(zero.value);
    }

    @Test public void missingSessionStaysOfflineAndWrongConversationIsMalformed() throws Exception {
        create(chain -> response(chain, 200, "{\"response\":{\"items\":[]}}"));
        session.set(new VkChatInfoRepository.Snapshot("", "", "9"));
        Result<ChatInfo> unauthorized = new Result<>();
        repository.info(2000000001L, unauthorized);
        await(() -> unauthorized.callbacks == 1);
        assertEquals(Kind.AUTH, unauthorized.error.kind);
        assertEquals(0, calls.get());

        session.set(new VkChatInfoRepository.Snapshot("synthetic-token", "", "9"));
        Result<ChatInfo> missing = new Result<>();
        repository.info(2000000001L, missing);
        await(() -> missing.callbacks == 1);
        assertEquals(Kind.MALFORMED, missing.error.kind);
        assertEquals(1, calls.get());
        // Without a secret the request is not signed at all.
        assertNull(requests.get(0).url().queryParameter("sig"));
    }

    @Test public void changedSessionCannotDeliverAnOldAccountsChat() throws Exception {
        CountDownLatch entered = new CountDownLatch(1), release = new CountDownLatch(1);
        create(chain -> {
            entered.countDown();
            try { if (!release.await(3, TimeUnit.SECONDS)) throw new IOException("Synthetic timeout"); }
            catch (InterruptedException ignored) { throw new IOException("Synthetic interruption"); }
            return response(chain, 200, "{\"response\":{\"items\":[{\"peer\":{\"id\":2000000001},"
                    + "\"chat_settings\":{\"title\":\"Old account chat\"}}]}}");
        });
        Result<ChatInfo> result = new Result<>();
        repository.info(2000000001L, result);
        shadowOf(Looper.getMainLooper()).idle();
        assertTrue(entered.await(3, TimeUnit.SECONDS));
        session.set(new VkChatInfoRepository.Snapshot("other-synthetic-token", "", "10"));
        release.countDown();
        await(() -> result.callbacks == 1);
        assertNull(result.value);
        assertEquals(Kind.AUTH, result.error.kind);
    }

    @Test public void failuresAreClassifiedWithoutLeakingPayloads() throws Exception {
        create(chain -> { throw new IOException("SYNTHETIC_PRIVATE_FAILURE"); });
        Result<ChatInfo> network = new Result<>();
        repository.info(2000000001L, network);
        await(() -> network.callbacks == 1);
        assertEquals(Kind.NETWORK, network.error.kind);
        assertFalse(network.error.toString().contains("PRIVATE"));

        create(chain -> response(chain, 200, "not json SYNTHETIC_PRIVATE"));
        Result<ChatInfo> malformed = new Result<>();
        repository.info(2000000001L, malformed);
        await(() -> malformed.callbacks == 1);
        assertEquals(Kind.MALFORMED, malformed.error.kind);
        assertFalse(malformed.error.toString().contains("PRIVATE"));

        create(chain -> response(chain, 403, "{}"));
        Result<ChatInfo> forbidden = new Result<>();
        repository.info(2000000001L, forbidden);
        await(() -> forbidden.callbacks == 1);
        assertEquals(Kind.ACCESS, forbidden.error.kind);
        assertEquals(403, forbidden.error.httpStatus);

        create(chain -> response(chain, 200, "{\"error\":{\"error_code\":6}}"));
        Result<ChatInfo> limited = new Result<>();
        repository.info(2000000001L, limited);
        await(() -> limited.callbacks == 1);
        assertEquals(Kind.RATE_LIMITED, limited.error.kind);
        assertEquals(6, limited.error.apiCode);
        assertEquals(4, calls.get());
    }

    @Test public void closeSuppressesCallbacksThatAreStillInFlight() throws Exception {
        CountDownLatch entered = new CountDownLatch(1), release = new CountDownLatch(1);
        create(chain -> {
            entered.countDown();
            try { release.await(3, TimeUnit.SECONDS); }
            catch (InterruptedException ignored) { throw new IOException("Synthetic interruption"); }
            return response(chain, 200, "{\"response\":{\"count\":1,\"items\":[{\"member_id\":3}]}}");
        });
        Result<Members> result = new Result<>();
        repository.members(2000000001L, result);
        shadowOf(Looper.getMainLooper()).idle();
        assertTrue(entered.await(3, TimeUnit.SECONDS));
        repository.close();
        release.countDown();
        shadowOf(Looper.getMainLooper()).idleFor(Duration.ofSeconds(2));
        assertEquals(0, result.callbacks);
    }

    @Test public void linksComeFromTwoListsAndKeepBothCursors() throws Exception {
        create(chain -> {
            if ("share".equals(chain.request().url().queryParameter("media_type"))) {
                boolean later = chain.request().url().queryParameter("start_from") != null;
                return response(chain, 200, later ? "{\"response\":{\"next_from\":\"\",\"items\":[]}}"
                        : "{\"response\":{\"next_from\":\"s2\",\"items\":[{\"message_id\":1,"
                        + "\"attachment\":{\"type\":\"link\",\"link\":{\"url\":\"https://a.invalid\",\"title\":\"A\"}}}]}}");
            }
            return response(chain, 200, "{\"response\":{\"next_from\":\"l2\",\"items\":[{\"message_id\":2,"
                    + "\"attachment\":{\"type\":\"link\",\"link\":{\"url\":\"https://b.invalid\",\"title\":\"B\"}}},"
                    + "{\"message_id\":1,\"attachment\":{\"type\":\"link\",\"link\":{\"url\":\"https://a.invalid\"}}}]}}");
        });
        Result<Page<Material>> first = new Result<>();
        repository.materials(41L, ChatInfoModels.LINK, "", first);
        await(() -> first.callbacks == 1);
        assertNull(first.error);
        assertEquals(2, calls.get());
        assertEquals("share", requests.get(0).url().queryParameter("media_type"));
        assertEquals("link", requests.get(1).url().queryParameter("media_type"));
        assertNull(requests.get(0).url().queryParameter("start_from"));
        assertEquals(2, first.value.items.size());
        assertEquals("https://a.invalid", first.value.items.get(0).url);
        assertEquals("A", first.value.items.get(0).title);
        assertEquals("https://b.invalid", first.value.items.get(1).url);
        assertEquals("s2|l2", first.value.nextFrom);
        assertTrue(first.value.hasMore);

        requests.clear();
        calls.set(0);
        Result<Page<Material>> second = new Result<>();
        repository.materials(41L, ChatInfoModels.LINK, "s2|l2", second);
        await(() -> second.callbacks == 1);
        assertEquals("s2", requests.get(0).url().queryParameter("start_from"));
        assertEquals("l2", requests.get(1).url().queryParameter("start_from"));
        assertEquals(2, second.value.items.size());
        assertEquals("|l2", second.value.nextFrom);
    }

    @Test public void linksStayVisibleWhenOneOfTheListsIsRefused() throws Exception {
        create(chain -> "share".equals(chain.request().url().queryParameter("media_type"))
                ? response(chain, 200, "{\"error\":{\"error_code\":15}}")
                : response(chain, 200, "{\"response\":{\"next_from\":\"\",\"items\":[{\"message_id\":4,"
                + "\"attachment\":{\"type\":\"link\",\"link\":{\"url\":\"https://c.invalid\"}}}]}}"));
        Result<Page<Material>> result = new Result<>();
        repository.materials(41L, ChatInfoModels.LINK, "", result);
        await(() -> result.callbacks == 1);
        assertNull(result.error);
        assertEquals(1, result.value.items.size());
        assertEquals("https://c.invalid", result.value.items.get(0).url);
        assertFalse(result.value.hasMore);
    }

    @Test public void refusedBothLinkListsIsAnErrorNotAnEmptyFolder() throws Exception {
        create(chain -> response(chain, 200, "{\"error\":{\"error_code\":15,\"error_msg\":\"SYNTHETIC_PRIVATE\"}}"));
        Result<Page<Material>> result = new Result<>();
        repository.materials(41L, ChatInfoModels.LINK, "", result);
        await(() -> result.callbacks == 1);
        assertNull(result.value);
        assertEquals(Kind.ACCESS, result.error.kind);
        assertEquals(15, result.error.apiCode);
        assertFalse(result.error.toString().contains("PRIVATE"));
        // Сбой сети у одного списка не подменяется пустым результатом.
        create(chain -> {
            if ("share".equals(chain.request().url().queryParameter("media_type")))
                return response(chain, 200, "{\"response\":{\"items\":[]}}");
            throw new IOException("SYNTHETIC_PRIVATE_FAILURE");
        });
        Result<Page<Material>> offline = new Result<>();
        repository.materials(41L, ChatInfoModels.LINK, "", offline);
        await(() -> offline.callbacks == 1);
        assertEquals(Kind.NETWORK, offline.error.kind);
    }

    @Test public void photosAreReadByCursor() throws Exception {
        create(chain -> response(chain, 200, "{\"response\":{\"next_from\":\"9438_2\",\"items\":[{\"message_id\":2,"
                + "\"attachment\":{\"type\":\"photo\",\"photo\":{\"id\":1,\"owner_id\":5,\"photo_130\":\"file:///p\"}}}]}}"));
        Result<Page<Material>> first = new Result<>();
        repository.materials(41L, ChatInfoModels.PHOTO, "", first);
        await(() -> first.callbacks == 1);
        Request request = requests.get(0);
        assertEquals("/method/messages.getHistoryAttachments", request.url().encodedPath());
        assertEquals("photo", request.url().queryParameter("media_type"));
        assertEquals("41", request.url().queryParameter("peer_id"));
        assertEquals("50", request.url().queryParameter("count"));
        assertEquals("1", request.url().queryParameter("photo_sizes"));
        assertNull(request.url().queryParameter("start_from"));
        assertEquals(1, first.value.items.size());
        assertEquals("9438_2", first.value.nextFrom);
        assertTrue(first.value.hasMore);

        repository.materials(41L, ChatInfoModels.PHOTO, first.value.nextFrom, new Result<>());
        await(() -> calls.get() == 2);
        assertEquals("9438_2", requests.get(1).url().queryParameter("start_from"));
    }

    @Test public void searchTrimsTheQueryAndSkipsTheNetworkForAnEmptyOne() throws Exception {
        create(chain -> response(chain, 200, "{\"response\":{\"count\":1,\"items\":[{\"id\":5,\"peer_id\":41,\"date\":1,"
                + "\"text\":\"hit\"}],\"profiles\":[{\"id\":41,\"first_name\":\"Ann\",\"last_name\":\"Bee\"}]}}"));
        Result<Page<ChatMessage>> blank = new Result<>();
        repository.search(41L, "   ", 0, blank);
        await(() -> blank.callbacks == 1);
        assertEquals(0, calls.get());
        assertTrue(blank.value.items.isEmpty());
        assertFalse(blank.value.hasMore);

        Result<Page<ChatMessage>> found = new Result<>();
        repository.search(41L, " needle ", 20, found);
        await(() -> found.callbacks == 1);
        Request request = requests.get(0);
        assertEquals("/method/messages.search", request.url().encodedPath());
        assertEquals("needle", request.url().queryParameter("q"));
        assertEquals("20", request.url().queryParameter("offset"));
        assertEquals("20", request.url().queryParameter("count"));
        assertEquals("41", request.url().queryParameter("peer_id"));
        assertEquals("1", request.url().queryParameter("extended"));
        assertEquals(1, found.value.items.size());
        assertEquals("hit", found.value.items.get(0).body);
        assertEquals("Ann Bee", found.value.items.get(0).author);
    }

    private void create(Interceptor transport) {
        OkHttpClient client = new OkHttpClient.Builder().addInterceptor(chain -> {
            calls.incrementAndGet();
            requests.add(chain.request());
            return transport.intercept(chain);
        }).build();
        repository = new VkChatInfoRepository(client, HttpUrl.get("https://synthetic-chat.invalid/"), session::get);
    }

    private static Response response(Interceptor.Chain chain, int code, String text) {
        ResponseBody body = ResponseBody.create(text, MediaType.get("application/json"));
        return new Response.Builder().request(chain.request()).protocol(Protocol.HTTP_1_1).code(code)
                .message("Synthetic").body(body).build();
    }

    /** Signature over the decoded parameters in wire order, exactly as the transport computes it. */
    private static String signature(String method, LinkedHashMap<String, String> form, Request request) throws Exception {
        StringBuilder raw = new StringBuilder("/method/").append(method).append('?');
        if (form != null) for (java.util.Map.Entry<String, String> field : form.entrySet()) {
            if (field.getKey().equals("sig")) continue;
            if (raw.charAt(raw.length() - 1) != '?') raw.append('&');
            raw.append(field.getKey()).append('=').append(field.getValue());
        } else for (int index = 0; index < request.url().querySize(); index++) {
            String name = request.url().queryParameterName(index);
            if (name.equals("sig")) continue;
            if (raw.charAt(raw.length() - 1) != '?') raw.append('&');
            raw.append(name).append('=').append(request.url().queryParameterValue(index));
        }
        StringBuilder output = new StringBuilder();
        for (byte value : MessageDigest.getInstance("MD5").digest((raw + "synthetic-secret").getBytes(StandardCharsets.UTF_8)))
            output.append(String.format(java.util.Locale.ROOT, "%02x", value & 255));
        return output.toString();
    }

    private static LinkedHashMap<String, String> form(Request request) throws Exception {
        okio.Buffer buffer = new okio.Buffer();
        request.body().writeTo(buffer);
        LinkedHashMap<String, String> result = new LinkedHashMap<>();
        for (String pair : buffer.readUtf8().split("&")) {
            int at = pair.indexOf('=');
            result.put(URLDecoder.decode(pair.substring(0, at), "UTF-8"), URLDecoder.decode(pair.substring(at + 1), "UTF-8"));
        }
        return result;
    }

    private static void await(BooleanSupplier condition) throws Exception {
        long until = System.nanoTime() + TimeUnit.SECONDS.toNanos(5);
        while (!condition.getAsBoolean() && System.nanoTime() < until) {
            shadowOf(Looper.getMainLooper()).idle();
            Thread.sleep(1);
        }
        assertTrue("Expected bounded synthetic callback", condition.getAsBoolean());
    }

    private static final class Result<T> implements ChatInfoRepository.Callback<T> {
        T value;
        ChatInfoError error;
        int callbacks;
        boolean main;
        @Override public void success(T value) { this.value = value; complete(); }
        @Override public void error(ChatInfoError error) { this.error = error; complete(); }
        private void complete() { callbacks++; main = Looper.myLooper() == Looper.getMainLooper(); }
    }
}
