package com.vktea.msg;

import static org.junit.Assert.*;
import static org.robolectric.Shadows.shadowOf;
import android.os.Looper;
import org.json.JSONObject;
import org.junit.After;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;
import org.robolectric.annotation.LooperMode;
import java.io.IOException;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.atomic.AtomicReference;
import okhttp3.FormBody;
import okhttp3.HttpUrl;
import okhttp3.MediaType;
import okhttp3.OkHttpClient;
import okhttp3.Protocol;
import okhttp3.Response;
import okhttp3.ResponseBody;

@RunWith(RobolectricTestRunner.class)
@Config(sdk = 28)
@LooperMode(LooperMode.Mode.PAUSED)
public class VkStickerRepositoryTest {
    private static final String CATALOG = "{\"response\":{\"stickers\":{\"items\":["
            + "{\"product\":{\"id\":7,\"title\":\"Synthetic pack\",\"active\":1,\"purchased\":1,\"stickers\":[{\"sticker_id\":42}]}},"
            + "{\"id\":8,\"active\":1,\"purchased\":0,\"promoted\":1,\"stickers\":[{\"sticker_id\":43}]},"
            + "{\"id\":9,\"active\":0,\"purchased\":1,\"stickers\":[{\"sticker_id\":44}]}]}}}";
    private final AtomicReference<VkStickerRepository.Credentials> session = new AtomicReference<>(
            new VkStickerRepository.Credentials("synthetic-token", "synthetic-secret", "1", 10));
    private VkStickerRepository repository;
    @After public void close() { if (repository != null) repository.close(); }

    @Test public void packIconsUseTrustedVkFieldsInBothCatalogFormats() throws Exception {
        JSONObject legacy = new JSONObject(CATALOG);
        JSONObject product = legacy.getJSONObject("response").getJSONObject("stickers")
                .getJSONArray("items").getJSONObject(0).getJSONObject("product");
        product.put("photo_70", "https://sun9.userapi.com/synthetic-legacy.png");
        assertEquals("https://sun9.userapi.com/synthetic-legacy.png", VkStickerRepository.parse(legacy).get(0).iconUrl);
        product.put("icon", new JSONObject().put("images", new org.json.JSONArray()
                .put(new JSONObject().put("url", "https://evil.example/x").put("width", 96).put("height", 96))
                .put(new JSONObject().put("url", "https://sun1.userapi.com/synthetic-icon.png").put("width", 96).put("height", 96))));
        assertEquals("https://sun1.userapi.com/synthetic-icon.png", VkStickerRepository.parse(legacy).get(0).iconUrl);
        String streamed = "{\"response\":{\"items\":[{\"id\":7,\"title\":\"Synthetic\",\"icon\":{\"images\":[{\"url\":\"https://sun1.userapi.com/synthetic-icon.png\",\"width\":96,\"height\":96}]},\"stickers\":[{\"sticker_id\":42}]}]}}";
        assertEquals("https://sun1.userapi.com/synthetic-icon.png", readProducts(streamed).packs.get(0).iconUrl);
        product.remove("icon");
        for (String invalid : new String[]{"http://vk.com/x", "https://vk.com.evil.example/x",
                "https://u:p@vk.com/x", "https://vk.com:444/x", "https://vk.com/x#fragment"}) {
            product.put("photo_70", invalid);
            assertEquals("", VkStickerRepository.parse(legacy).get(0).iconUrl);
        }
    }

    @Test public void actualCatalogOnlyKeepsActivePurchasedAndValidIds() throws Exception {
        List<StickerPack> packs = VkStickerRepository.parse(new JSONObject(CATALOG));
        assertEquals(1, packs.size()); assertEquals(7, packs.get(0).id);
        assertEquals("Synthetic pack", packs.get(0).title); assertEquals(1, packs.get(0).stickers.size());
        assertEquals(42, packs.get(0).stickers.get(0).id);
        assertEquals("https://vk.com/sticker/1-42-128b", packs.get(0).stickers.get(0).imageUrl);
        try { VkStickerRepository.parse(new JSONObject("{\"response\":{}}")); fail(); } catch (IllegalArgumentException expected) { }
        try { VkStickerRepository.parse(new JSONObject("{\"response\":{\"stickers\":[]},\"execute_errors\":[{}]}")); fail(); } catch (IllegalArgumentException expected) { }
        JSONObject denied = new JSONObject(CATALOG);
        denied.getJSONObject("response").getJSONObject("stickers").getJSONArray("items").getJSONObject(0)
                .getJSONObject("product").getJSONArray("stickers").getJSONObject(0).put("is_allowed", false);
        assertTrue(VkStickerRepository.parse(denied).isEmpty());
        JSONObject urls = new JSONObject(CATALOG);
        urls.getJSONObject("response").getJSONObject("stickers").getJSONArray("items").getJSONObject(0)
                .getJSONObject("product").getJSONArray("stickers").getJSONObject(0).put("images", new org.json.JSONArray()
                        .put(new JSONObject().put("url", "https://evil.invalid/synthetic").put("width", 128).put("height", 128))
                        .put(new JSONObject().put("url", "https://sun1.userapi.com/synthetic").put("width", 256).put("height", 256)));
        assertEquals("https://sun1.userapi.com/synthetic", VkStickerRepository.parse(urls).get(0).stickers.get(0).imageUrl);
    }

    @Test public void freshMemoryCatalogIsSharedAcrossPanelsAndStillAuthorizesOnlyExplicitSend() throws Exception {
        AtomicInteger calls = new AtomicInteger();
        AtomicLong now = new AtomicLong(100);
        VkStickerRepository.CatalogCache cache = new VkStickerRepository.CatalogCache();
        OkHttpClient client = new OkHttpClient.Builder().addInterceptor(chain -> {
            calls.incrementAndGet();
            return response(chain, chain.request().url().encodedPath().endsWith("messages.send")
                    ? "{\"response\":101}" : CATALOG);
        }).build();
        HttpUrl url = HttpUrl.get("https://synthetic.invalid/");
        VkStickerRepository first = new VkStickerRepository(client, url, session::get, cache, now::get);
        repository = first;
        Result<List<StickerPack>> original = new Result<>(); first.load(original); await(original);
        assertNull(original.error); assertEquals(1, calls.get());
        first.close();

        repository = new VkStickerRepository(client, url, session::get, cache, now::get);
        Result<List<StickerPack>> cached = new Result<>(); repository.load(cached);
        assertFalse("Cache callbacks must still be asynchronous", cached.done);
        await(cached); assertNull(cached.error); assertEquals(42, cached.value.get(0).stickers.get(0).id);
        assertEquals("Opening another panel must not send or refetch", 1, calls.get());
        Result<Long> sent = new Result<>(); repository.send(7, 42, 123, sent); await(sent);
        assertEquals(Long.valueOf(101), sent.value); assertEquals(2, calls.get());
        Result<Long> unowned = new Result<>(); repository.send(7, 43, 123, unowned); await(unowned);
        assertEquals(StickerError.ACCESS, unowned.error); assertEquals(2, calls.get());

        Result<List<StickerPack>> canceled = new Result<>();
        StickerRepository.Request request = repository.load(canceled); request.cancel();
        shadowOf(Looper.getMainLooper()).idle(); assertFalse(canceled.done); assertEquals(2, calls.get());

        VkStickerRepository closing = new VkStickerRepository(client, url, session::get, cache, now::get);
        Result<List<StickerPack>> closed = new Result<>(); closing.load(closed); closing.close();
        shadowOf(Looper.getMainLooper()).idle(); assertFalse(closed.done); assertEquals(2, calls.get());

        Result<List<StickerPack>> stale = new Result<>(); repository.load(stale);
        session.set(new VkStickerRepository.Credentials("other-token", "other-secret", "2", 11));
        await(stale); assertEquals(StickerError.AUTH, stale.error); assertNull(stale.value); assertEquals(2, calls.get());
        Result<List<StickerPack>> otherAccount = new Result<>(); repository.load(otherAccount); await(otherAccount);
        assertNull(otherAccount.error); assertEquals(3, calls.get());
        now.addAndGet(VkStickerRepository.CatalogCache.TTL_MS);
        Result<List<StickerPack>> expired = new Result<>(); repository.load(expired); await(expired);
        assertNull(expired.error); assertEquals(4, calls.get());
        cache.clear();
        Result<List<StickerPack>> cleared = new Result<>(); repository.load(cleared); await(cleared);
        assertNull(cleared.error); assertEquals(5, calls.get());
    }

    @Test public void failedCatalogLoadsAreNotCached() throws Exception {
        AtomicInteger calls = new AtomicInteger();
        VkStickerRepository.CatalogCache cache = new VkStickerRepository.CatalogCache();
        OkHttpClient client = new OkHttpClient.Builder().addInterceptor(chain ->
                response(chain, calls.incrementAndGet() == 1 ? "{\"error\":{\"error_code\":6}}" : CATALOG)).build();
        repository = new VkStickerRepository(client, HttpUrl.get("https://synthetic.invalid/"), session::get, cache, () -> 100);
        Result<List<StickerPack>> failed = new Result<>(); repository.load(failed); await(failed);
        assertEquals(StickerError.RATE_LIMITED, failed.error); assertEquals(1, calls.get());
        Result<List<StickerPack>> retried = new Result<>(); repository.load(retried); await(retried);
        assertNull(retried.error); assertEquals(2, calls.get());
        Result<List<StickerPack>> cached = new Result<>(); repository.load(cached); await(cached);
        assertNull(cached.error); assertEquals(2, calls.get());
    }

    @Test public void emptyLegacyCatalogChecksPurchasedProductsOnce() throws Exception {
        AtomicInteger calls = new AtomicInteger();
        AtomicReference<String> legacy = new AtomicReference<>("{\"response\":{\"stickers\":{\"items\":[]}}}");
        OkHttpClient client = new OkHttpClient.Builder().addInterceptor(chain -> {
            calls.incrementAndGet();
            if (chain.request().url().encodedPath().endsWith("execute.getStickerProducts"))
                return response(chain, legacy.get());
            assertEquals("/method/store.getProducts", chain.request().url().encodedPath());
            assertEquals("purchased", chain.request().url().queryParameter("filters"));
            return response(chain, "{\"response\":{\"count\":1,\"items\":[{\"id\":7,\"stickers\":[{\"sticker_id\":42}]}]}}");
        }).build();
        repository = new VkStickerRepository(client, HttpUrl.get("https://synthetic.invalid/"), session::get);
        Result<List<StickerPack>> result = new Result<>(); repository.load(result); await(result);
        assertNull(result.error); assertEquals(1, result.value.size());
        assertEquals(42, result.value.get(0).stickers.get(0).id); assertEquals(2, calls.get());
        legacy.set("{\"response\":{\"stickers\":{\"items\":[{\"id\":7,\"stickers\":[{\"sticker_id\":42}]}]}}}");
        Result<List<StickerPack>> omittedFlags = new Result<>(); repository.load(omittedFlags); await(omittedFlags);
        assertNull(omittedFlags.error); assertEquals(1, omittedFlags.value.size()); assertEquals(4, calls.get());
    }

    @Test public void unknownLegacyShapeAndTrulyEmptyPurchasedCatalogDoNotLoop() throws Exception {
        AtomicInteger calls = new AtomicInteger();
        OkHttpClient client = new OkHttpClient.Builder().addInterceptor(chain -> {
            calls.incrementAndGet();
            return response(chain, chain.request().url().encodedPath().endsWith("execute.getStickerProducts")
                    ? "{\"response\":{\"unexpected\":[]}}" : "{\"response\":{\"count\":0,\"items\":[]}}");
        }).build();
        repository = new VkStickerRepository(client, HttpUrl.get("https://synthetic.invalid/"), session::get);
        Result<List<StickerPack>> result = new Result<>(); repository.load(result); await(result);
        assertNull(result.error); assertTrue(result.value.isEmpty()); assertEquals(2, calls.get());
    }

    @Test public void twoUnknownMethodsStopAfterOneFallback() throws Exception {
        AtomicInteger calls = new AtomicInteger();
        OkHttpClient client = new OkHttpClient.Builder().addInterceptor(chain -> {
            calls.incrementAndGet(); return response(chain, "{\"error\":{\"error_code\":3}}");
        }).build();
        repository = new VkStickerRepository(client, HttpUrl.get("https://synthetic.invalid/"), session::get);
        Result<List<StickerPack>> result = new Result<>(); repository.load(result); await(result);
        assertEquals(StickerError.UNAVAILABLE, result.error); assertEquals(2, calls.get());
    }

    @Test public void purchasedProductsAcceptOptionalMissingFlagsButRejectExplicitNegatives() throws Exception {
        JSONObject root = new JSONObject("{\"response\":{\"items\":["
                + "{\"id\":7,\"stickers\":[{\"sticker_id\":42}]},"
                + "{\"id\":8,\"active\":0,\"stickers\":[{\"sticker_id\":43}]},"
                + "{\"id\":9,\"purchased\":0,\"stickers\":[{\"sticker_id\":44}]},"
                + "{\"id\":10,\"stickers\":[{\"sticker_id\":45,\"is_allowed\":false}]}]}}");
        List<StickerPack> packs = VkStickerRepository.parseProducts(root);
        assertEquals(1, packs.size());
        assertEquals(7, packs.get(0).id);
        assertEquals(42, packs.get(0).stickers.get(0).id);
    }

    @Test public void explicitUnavailableExecuteErrorsUseExactlyOneOfficialCatalogFallback() throws Exception {
        AtomicInteger calls = new AtomicInteger();
        AtomicReference<String> executeResponse = new AtomicReference<>("{\"error\":{\"error_code\":15}}");
        OkHttpClient client = new OkHttpClient.Builder().addInterceptor(chain -> {
            calls.incrementAndGet();
            if (chain.request().url().encodedPath().endsWith("execute.getStickerProducts"))
                return response(chain, executeResponse.get());
            assertEquals("/method/store.getProducts", chain.request().url().encodedPath());
            assertEquals("purchased", chain.request().url().queryParameter("filters"));
            return response(chain, "{\"response\":{\"count\":1,\"items\":[{\"id\":7,\"stickers\":[{\"sticker_id\":42}]}]}}");
        }).build();
        repository = new VkStickerRepository(client, HttpUrl.get("https://synthetic.invalid/"), session::get);
        Result<List<StickerPack>> deniedExecute = new Result<>(); repository.load(deniedExecute); await(deniedExecute);
        assertEquals(1, deniedExecute.value.size()); assertEquals(2, calls.get());
        executeResponse.set("{\"response\":false,\"execute_errors\":[{\"error_code\":3}]}");
        Result<List<StickerPack>> nested = new Result<>(); repository.load(nested); await(nested);
        assertEquals(1, nested.value.size()); assertEquals(4, calls.get());
        executeResponse.set("{\"response\":false,\"execute_errors\":[{\"error_code\":3},{\"error_code\":6}]}");
        Result<List<StickerPack>> limited = new Result<>(); repository.load(limited); await(limited);
        assertEquals(StickerError.RATE_LIMITED, limited.error); assertEquals(5, calls.get());
        executeResponse.set("{\"response\":false,\"execute_errors\":[{\"error_code\":5}]}");
        Result<List<StickerPack>> auth = new Result<>(); repository.load(auth); await(auth);
        assertEquals(StickerError.AUTH, auth.error); assertEquals(6, calls.get());
    }

    @Test public void missingExecuteMethodFallsBackOnceToOfficialProductsButFloodDoesNot() throws Exception {
        AtomicInteger calls = new AtomicInteger(); AtomicInteger apiError = new AtomicInteger(3);
        OkHttpClient client = new OkHttpClient.Builder().addInterceptor(chain -> {
            calls.incrementAndGet();
            if (chain.request().url().encodedPath().endsWith("execute.getStickerProducts"))
                return response(chain, "{\"error\":{\"error_code\":" + apiError.get() + "}}");
            assertEquals("/method/store.getProducts", chain.request().url().encodedPath());
            return response(chain, "{\"response\":{\"count\":1,\"items\":[{\"id\":7,\"active\":1,\"purchased\":1,\"stickers\":[{\"sticker_id\":42}]}]}}");
        }).build();
        repository = new VkStickerRepository(client, HttpUrl.get("https://synthetic.invalid/"), session::get);
        Result<List<StickerPack>> fallback = new Result<>(); repository.load(fallback); await(fallback);
        assertEquals(1, fallback.value.size()); assertEquals(2, calls.get());
        apiError.set(6);
        Result<List<StickerPack>> limited = new Result<>(); repository.load(limited); await(limited);
        assertEquals(StickerError.RATE_LIMITED, limited.error); assertEquals(3, calls.get());
    }

    @Test public void executeRuntimeErrorFallsBackExactlyOnceForTopLevelAndNestedErrors() throws Exception {
        AtomicInteger calls = new AtomicInteger();
        AtomicReference<String> execute = new AtomicReference<>("{\"error\":{\"error_code\":13}}");
        AtomicReference<String> products = new AtomicReference<>("{\"response\":{\"items\":[{\"id\":7,\"stickers\":[{\"sticker_id\":42}]}]}}");
        OkHttpClient client = new OkHttpClient.Builder().addInterceptor(chain -> {
            calls.incrementAndGet();
            if (chain.request().url().encodedPath().endsWith("execute.getStickerProducts")) return response(chain, execute.get());
            assertEquals("/method/store.getProducts", chain.request().url().encodedPath());
            return response(chain, products.get());
        }).build();
        repository = new VkStickerRepository(client, HttpUrl.get("https://synthetic.invalid/"), session::get);
        Result<List<StickerPack>> topLevel = new Result<>(); repository.load(topLevel); await(topLevel);
        assertNull(topLevel.error); assertEquals(42, topLevel.value.get(0).stickers.get(0).id); assertEquals(2, calls.get());
        execute.set("{\"response\":false,\"execute_errors\":[{\"error_code\":13}]}");
        Result<List<StickerPack>> nested = new Result<>(); repository.load(nested); await(nested);
        assertNull(nested.error); assertEquals(42, nested.value.get(0).stickers.get(0).id); assertEquals(4, calls.get());
        products.set("{\"error\":{\"error_code\":7}}");
        Result<List<StickerPack>> denied = new Result<>(); repository.load(denied); await(denied);
        assertEquals(StickerError.ACCESS, denied.error); assertEquals(6, calls.get());
        assertEquals(StickerDiagnostic.Endpoint.PRODUCTS, denied.diagnostic.endpoint);
        assertEquals(StickerDiagnostic.Stage.API, denied.diagnostic.stage); assertEquals(7, denied.diagnostic.code);
    }

    @Test public void runtimeMixedWithAuthorizationFloodOrUnknownDoesNotFallback() throws Exception {
        AtomicInteger calls = new AtomicInteger();
        AtomicInteger otherCode = new AtomicInteger(5);
        OkHttpClient client = new OkHttpClient.Builder().addInterceptor(chain -> {
            calls.incrementAndGet();
            assertEquals("/method/execute.getStickerProducts", chain.request().url().encodedPath());
            return response(chain, "{\"response\":false,\"execute_errors\":[{\"error_code\":13},{\"error_code\":"
                    + otherCode.get() + "}]}");
        }).build();
        repository = new VkStickerRepository(client, HttpUrl.get("https://synthetic.invalid/"), session::get);
        Result<List<StickerPack>> auth = new Result<>(); repository.load(auth); await(auth);
        assertEquals(StickerError.AUTH, auth.error); assertEquals(5, auth.diagnostic.code); assertEquals(1, calls.get());
        otherCode.set(6);
        Result<List<StickerPack>> limited = new Result<>(); repository.load(limited); await(limited);
        assertEquals(StickerError.RATE_LIMITED, limited.error); assertEquals(6, limited.diagnostic.code); assertEquals(2, calls.get());
        otherCode.set(14);
        Result<List<StickerPack>> captcha = new Result<>(); repository.load(captcha); await(captcha);
        assertEquals(StickerError.UNAVAILABLE, captcha.error); assertEquals(14, captcha.diagnostic.code); assertEquals(3, calls.get());
        otherCode.set(42);
        Result<List<StickerPack>> unknown = new Result<>(); repository.load(unknown); await(unknown);
        assertEquals(StickerError.UNAVAILABLE, unknown.error); assertEquals(42, unknown.diagnostic.code); assertEquals(4, calls.get());
    }

    @Test public void explicitChoiceSendsOneSignedPostWithStableRandomAndChatIdentity() throws Exception {
        AtomicReference<okhttp3.Request> request = new AtomicReference<>(); AtomicInteger calls = new AtomicInteger();
        OkHttpClient client = new OkHttpClient.Builder().addInterceptor(chain -> {
            calls.incrementAndGet(); request.set(chain.request());
            return response(chain, chain.request().url().encodedPath().endsWith("messages.send") ? "{\"response\":101}" : CATALOG);
        }).build();
        repository = new VkStickerRepository(client, HttpUrl.get("https://synthetic.invalid/"), session::get);
        Result<List<StickerPack>> load = new Result<>(); repository.load(load); await(load);
        assertEquals(1, load.value.size());
        assertEquals("execute.getStickerProducts", request.get().url().pathSegments().get(1));
        Result<Long> sent = new Result<>(); repository.send(2_000_000_003L, 42, 777, sent); await(sent);
        assertEquals(Long.valueOf(101), sent.value); assertEquals(2, calls.get());
        assertEquals("POST", request.get().method()); assertNull(request.get().url().query());
        FormBody form = (FormBody) request.get().body();
        assertEquals("3", field(form, "chat_id")); assertNull(field(form, "peer_id"));
        assertEquals("42", field(form, "sticker_id")); assertEquals("777", field(form, "random_id")); assertNotNull(field(form, "sig"));
        StringBuilder signed = new StringBuilder("/method/messages.send?");
        for (int i = 0; i < form.size(); i++) {
            if (form.name(i).equals("sig")) continue;
            if (signed.charAt(signed.length() - 1) != '?') signed.append('&');
            signed.append(form.name(i)).append('=').append(form.value(i));
        }
        byte[] digest = java.security.MessageDigest.getInstance("MD5").digest(
                signed.append("synthetic-secret").toString().getBytes(java.nio.charset.StandardCharsets.UTF_8));
        StringBuilder expected = new StringBuilder();
        for (byte value : digest) expected.append(String.format(java.util.Locale.ROOT, "%02x", value & 255));
        assertEquals(expected.toString(), field(form, "sig"));
        Result<Long> blocked = new Result<>(); repository.send(7, 43, 777, blocked); await(blocked);
        assertEquals(StickerError.ACCESS, blocked.error); assertEquals(2, calls.get());
    }

    @Test public void networkFailureIsUnconfirmedAndNeverResends() throws Exception {
        AtomicInteger calls = new AtomicInteger();
        OkHttpClient client = new OkHttpClient.Builder().addInterceptor(chain -> {
            calls.incrementAndGet();
            if (chain.request().url().encodedPath().endsWith("messages.send")) throw new IOException("synthetic private data");
            return response(chain, CATALOG);
        }).build();
        repository = new VkStickerRepository(client, HttpUrl.get("https://synthetic.invalid/"), session::get);
        Result<List<StickerPack>> load = new Result<>(); repository.load(load); await(load);
        Result<Long> result = new Result<>(); repository.send(7, 42, 9, result); await(result);
        assertEquals(StickerError.UNCONFIRMED, result.error); assertEquals(2, calls.get());
    }

    @Test public void realOkHttp503RetryAfterZeroCannotRepeatStickerSend() throws Exception {
        AtomicInteger received = new AtomicInteger();
        CountDownLatch finished = new CountDownLatch(1);
        try (java.net.ServerSocket server = new java.net.ServerSocket(0, 2, java.net.InetAddress.getByName("127.0.0.1"))) {
            server.setSoTimeout(3000);
            Thread listener = new Thread(() -> {
                try {
                    while (!server.isClosed()) try (java.net.Socket socket = server.accept()) {
                        socket.setSoTimeout(1500);
                        java.io.BufferedReader input = new java.io.BufferedReader(new java.io.InputStreamReader(
                                socket.getInputStream(), java.nio.charset.StandardCharsets.US_ASCII));
                        int length = 0; String line;
                        while ((line = input.readLine()) != null && !line.isEmpty()) {
                            if (line.toLowerCase(java.util.Locale.ROOT).startsWith("content-length:"))
                                length = Integer.parseInt(line.substring(line.indexOf(':') + 1).trim());
                        }
                        for (int i = 0; i < length; i++) if (input.read() < 0) break;
                        received.incrementAndGet(); server.setSoTimeout(800);
                        socket.getOutputStream().write(("HTTP/1.1 503 Synthetic\r\nRetry-After: 0\r\n"
                                + "Content-Length: 0\r\nConnection: close\r\n\r\n")
                                .getBytes(java.nio.charset.StandardCharsets.US_ASCII));
                        socket.getOutputStream().flush();
                    }
                } catch (java.net.SocketTimeoutException expected) { }
                catch (IOException ignored) { }
                finally { finished.countDown(); }
            }, "synthetic-sticker-loopback");
            listener.start();
            OkHttpClient client = new OkHttpClient.Builder().addInterceptor(chain ->
                    chain.request().url().encodedPath().endsWith("execute.getStickerProducts")
                            ? response(chain, CATALOG) : chain.proceed(chain.request())).build();
            repository = new VkStickerRepository(client, HttpUrl.get("http://127.0.0.1:" + server.getLocalPort() + "/"), session::get);
            Result<List<StickerPack>> load = new Result<>(); repository.load(load); await(load);
            assertNotNull(load.value);
            Result<Long> sent = new Result<>(); repository.send(7, 42, 777, sent); await(sent);
            assertEquals(StickerError.UNCONFIRMED, sent.error);
            assertTrue(finished.await(3, TimeUnit.SECONDS));
            assertEquals(1, received.get());
        }
    }

    @Test public void changedSessionCannotReceiveOldCatalogOrSendCachedPack() throws Exception {
        CountDownLatch entered = new CountDownLatch(1), release = new CountDownLatch(1);
        OkHttpClient client = new OkHttpClient.Builder().addInterceptor(chain -> {
            entered.countDown();
            try { if (!release.await(5, TimeUnit.SECONDS)) throw new IOException(); }
            catch (InterruptedException error) { throw new IOException(); }
            return response(chain, CATALOG);
        }).build();
        repository = new VkStickerRepository(client, HttpUrl.get("https://synthetic.invalid/"), session::get);
        Result<List<StickerPack>> result = new Result<>(); repository.load(result);
        assertTrue(entered.await(5, TimeUnit.SECONDS));
        session.set(new VkStickerRepository.Credentials("synthetic-token", "synthetic-secret", "1", 11));
        release.countDown(); await(result); assertEquals(StickerError.AUTH, result.error);
        Result<Long> send = new Result<>(); repository.send(7, 42, 5, send); await(send); assertEquals(StickerError.ACCESS, send.error);
    }

    @Test public void diagnosticsExposeOnlyFixedStageAndNumericCodeWithoutExtraRequests() throws Exception {
        AtomicInteger calls = new AtomicInteger();
        AtomicReference<String> body = new AtomicReference<>("{\"error\":{\"error_code\":42,\"error_msg\":\"synthetic-private-text\"}}");
        AtomicInteger httpCode = new AtomicInteger(200);
        OkHttpClient client = new OkHttpClient.Builder().addInterceptor(chain -> {
            calls.incrementAndGet();
            if (httpCode.get() == 0) throw new IOException("synthetic-private-text");
            return new Response.Builder().request(chain.request()).protocol(Protocol.HTTP_1_1)
                    .code(httpCode.get()).message("Synthetic").body(ResponseBody.create(MediaType.get("application/json"), body.get())).build();
        }).build();
        repository = new VkStickerRepository(client, HttpUrl.get("https://synthetic.invalid/"), session::get);
        Result<List<StickerPack>> api = new Result<>(); repository.load(api); await(api);
        assertEquals(StickerError.UNAVAILABLE, api.error);
        assertEquals(StickerDiagnostic.Endpoint.EXECUTE, api.diagnostic.endpoint);
        assertEquals(StickerDiagnostic.Stage.API, api.diagnostic.stage); assertEquals(42, api.diagnostic.code);
        assertEquals(1, calls.get());
        body.set("{\"response\":false,\"execute_errors\":[{\"error_code\":6,\"error_msg\":\"synthetic-private-text\"}]}");
        Result<List<StickerPack>> nested = new Result<>(); repository.load(nested); await(nested);
        assertEquals(StickerDiagnostic.Stage.EXECUTE_API, nested.diagnostic.stage);
        assertEquals(6, nested.diagnostic.code); assertEquals(2, calls.get());
        httpCode.set(503);
        Result<List<StickerPack>> http = new Result<>(); repository.load(http); await(http);
        assertEquals(StickerDiagnostic.Stage.HTTP, http.diagnostic.stage); assertEquals(503, http.diagnostic.code);
        assertEquals(3, calls.get());
        httpCode.set(200); body.set("not-json synthetic-private-text");
        Result<List<StickerPack>> format = new Result<>(); repository.load(format); await(format);
        assertEquals(StickerDiagnostic.Stage.RESPONSE_FORMAT, format.diagnostic.stage); assertEquals(0, format.diagnostic.code);
        assertEquals(4, calls.get());
        httpCode.set(0);
        Result<List<StickerPack>> network = new Result<>(); repository.load(network); await(network);
        assertEquals(StickerError.NETWORK, network.error);
        assertEquals(StickerDiagnostic.Stage.NETWORK, network.diagnostic.stage); assertEquals(0, network.diagnostic.code);
        assertEquals(5, calls.get());
    }

    @Test public void diagnosticReportsFallbackEndpointAndBoundsCode() throws Exception {
        AtomicInteger calls = new AtomicInteger();
        OkHttpClient client = new OkHttpClient.Builder().addInterceptor(chain -> {
            calls.incrementAndGet();
            return response(chain, chain.request().url().encodedPath().endsWith("execute.getStickerProducts")
                    ? "{\"error\":{\"error_code\":3}}" : "{\"error\":{\"error_code\":987654}}" );
        }).build();
        repository = new VkStickerRepository(client, HttpUrl.get("https://synthetic.invalid/"), session::get);
        Result<List<StickerPack>> result = new Result<>(); repository.load(result); await(result);
        assertEquals(StickerDiagnostic.Endpoint.PRODUCTS, result.diagnostic.endpoint);
        assertEquals(StickerDiagnostic.Stage.API, result.diagnostic.stage); assertEquals(0, result.diagnostic.code);
        assertEquals(2, calls.get());
    }

    @Test public void productsStreamHandlesLargeBodyWithoutRepeatingRequests() throws Exception {
        AtomicInteger calls = new AtomicInteger();
        OkHttpClient client = new OkHttpClient.Builder().addInterceptor(chain -> {
            calls.incrementAndGet();
            if (chain.request().url().encodedPath().endsWith("execute.getStickerProducts"))
                return response(chain, "{\"response\":false,\"execute_errors\":[{\"error_code\":13}]}");
            return streamedResponse(chain, 4L * 1024 * 1024 + 128);
        }).build();
        repository = new VkStickerRepository(client, HttpUrl.get("https://synthetic.invalid/"), session::get);
        Result<List<StickerPack>> result = new Result<>(); repository.load(result); await(result);
        assertNull(result.error); assertEquals(1, result.value.size());
        assertEquals(42, result.value.get(0).stickers.get(0).id); assertEquals(2, calls.get());
    }

    @Test public void productsStreamStopsOversizeResponseWithoutRetry() throws Exception {
        AtomicInteger calls = new AtomicInteger();
        OkHttpClient client = new OkHttpClient.Builder().addInterceptor(chain -> {
            calls.incrementAndGet();
            if (chain.request().url().encodedPath().endsWith("execute.getStickerProducts"))
                return response(chain, "{\"error\":{\"error_code\":13}}");
            return streamedResponse(chain, StickerProductsReader.MAX_BYTES + 1024);
        }).build();
        repository = new VkStickerRepository(client, HttpUrl.get("https://synthetic.invalid/"), session::get);
        Result<List<StickerPack>> result = new Result<>(); repository.load(result); await(result);
        assertEquals(StickerError.UNAVAILABLE, result.error);
        assertEquals(StickerDiagnostic.Endpoint.PRODUCTS, result.diagnostic.endpoint);
        assertEquals(StickerDiagnostic.Stage.BODY_LIMIT, result.diagnostic.stage);
        assertEquals(2, calls.get());
    }

    @Test public void productsStreamRejectsOversizePackWithLimitDiagnostic() throws Exception {
        StringBuilder payload = new StringBuilder("{\"response\":{\"items\":[{\"id\":7,\"stickers\":[");
        for (int i = 1; i <= 1001; i++) {
            if (i > 1) payload.append(',');
            payload.append("{\"sticker_id\":").append(i).append('}');
        }
        payload.append("]}]}}");
        AtomicInteger calls = new AtomicInteger();
        OkHttpClient client = new OkHttpClient.Builder().addInterceptor(chain -> {
            calls.incrementAndGet();
            return response(chain, chain.request().url().encodedPath().endsWith("execute.getStickerProducts")
                    ? "{\"error\":{\"error_code\":13}}" : payload.toString());
        }).build();
        repository = new VkStickerRepository(client, HttpUrl.get("https://synthetic.invalid/"), session::get);
        Result<List<StickerPack>> result = new Result<>(); repository.load(result); await(result);
        assertEquals(StickerError.UNAVAILABLE, result.error);
        assertEquals(StickerDiagnostic.Endpoint.PRODUCTS, result.diagnostic.endpoint);
        assertEquals(StickerDiagnostic.Stage.BODY_LIMIT, result.diagnostic.stage);
        assertEquals(2, calls.get());
    }

    @Test public void malformedProductsStreamReportsFormatRatherThanNetwork() throws Exception {
        AtomicInteger calls = new AtomicInteger();
        OkHttpClient client = new OkHttpClient.Builder().addInterceptor(chain -> {
            calls.incrementAndGet();
            return response(chain, chain.request().url().encodedPath().endsWith("execute.getStickerProducts")
                    ? "{\"error\":{\"error_code\":13}}" : "{\"response\":{\"items\":[");
        }).build();
        repository = new VkStickerRepository(client, HttpUrl.get("https://synthetic.invalid/"), session::get);
        Result<List<StickerPack>> result = new Result<>(); repository.load(result); await(result);
        assertEquals(StickerError.UNAVAILABLE, result.error);
        assertEquals(StickerDiagnostic.Stage.RESPONSE_FORMAT, result.diagnostic.stage);
        assertEquals(2, calls.get());
    }

    @Test public void productsStreamLimitsStringsNumbersAndNestingBeforeParsing() throws Exception {
        StringBuilder payload = new StringBuilder("{\"response\":{\"ignored\":\"");
        for (int i = 0; i <= StickerProductsReader.MAX_STRING_BYTES; i++) payload.append('x');
        payload.append("\",\"items\":[]}}");
        try { readProducts(payload.toString()); fail("Oversized string must stop"); }
        catch (StickerProductsReader.BodyLimitException expected) { }
        payload = new StringBuilder("{\"response\":{\"ignored\":");
        for (int i = 0; i <= StickerProductsReader.MAX_STRING_BYTES; i++) payload.append('1');
        payload.append(",\"items\":[]}}");
        try { readProducts(payload.toString()); fail("Oversized number must stop"); }
        catch (StickerProductsReader.BodyLimitException expected) { }
        payload = new StringBuilder("{\"response\":{\"ignored\":");
        for (int i = 0; i < 129; i++) payload.append('[');
        for (int i = 0; i < 129; i++) payload.append(']');
        payload.append(",\"items\":[]}}");
        try { readProducts(payload.toString()); fail("Excessive nesting must stop"); }
        catch (StickerProductsReader.BodyLimitException expected) { }
        StickerProductsReader.Result normal = readProducts("{\"response\":{\"ignored\":\"escaped \\\" quote and \\\\ slash\",\"items\":[]}}");
        assertNull(normal.errorCode); assertTrue(normal.packs.isEmpty());
    }

    private static StickerProductsReader.Result readProducts(String body) throws Exception {
        return StickerProductsReader.read(new java.io.ByteArrayInputStream(body.getBytes(java.nio.charset.StandardCharsets.UTF_8)));
    }

    @Test public void prefetchAndPanelShareOneRequestAndCanSendAfterIt() throws Exception {
        AtomicInteger calls = new AtomicInteger();
        CountDownLatch entered = new CountDownLatch(1), release = new CountDownLatch(1);
        OkHttpClient client = new OkHttpClient.Builder().addInterceptor(chain -> {
            calls.incrementAndGet();
            if (chain.request().url().encodedPath().endsWith("messages.send")) return response(chain, "{\"response\":101}");
            entered.countDown();
            try { if (!release.await(5, TimeUnit.SECONDS)) throw new IOException(); }
            catch (InterruptedException error) { throw new IOException(); }
            return response(chain, CATALOG);
        }).build();
        VkStickerRepository.CatalogCache cache = new VkStickerRepository.CatalogCache();
        VkStickerRepository.WarmupHub hub = new VkStickerRepository.WarmupHub();
        HttpUrl endpoint = HttpUrl.get("https://synthetic.invalid/");
        VkStickerRepository prefetch = new VkStickerRepository(client, endpoint, session::get, cache, () -> 100, hub);
        repository = new VkStickerRepository(client, endpoint, session::get, cache, () -> 100, hub);
        try {
            assertTrue(hub.start(prefetch)); assertTrue(entered.await(5, TimeUnit.SECONDS));
            // A delayed change notification for an earlier session must not cancel
            // the already-started warm-up belonging to the current generation.
            hub.resetIfDifferent(10);
            Result<List<StickerPack>> result = new Result<>(); repository.load(result);
            assertEquals(1, calls.get()); release.countDown(); await(result);
            assertNull(result.error); assertEquals(42, result.value.get(0).stickers.get(0).id);
            cache.clearIfDifferent(10);
            assertNotNull(cache.get(session.get(), java.util.Locale.getDefault().getLanguage(), 100));
            assertEquals(1, calls.get());
            Result<Long> sent = new Result<>(); repository.send(7, 42, 777, sent); await(sent);
            assertEquals(Long.valueOf(101), sent.value); assertEquals(2, calls.get());
            VkStickerRepository next = new VkStickerRepository(client, endpoint, session::get, cache, () -> 100, hub);
            try { assertFalse(hub.start(next)); } finally { next.close(); }
        } finally { release.countDown(); hub.reset(); prefetch.close(); }
    }

    @Test public void prefetchFloodIsShownWithoutRetryUntilExplicitRequest() throws Exception {
        AtomicInteger calls = new AtomicInteger();
        CountDownLatch entered = new CountDownLatch(1), release = new CountDownLatch(1);
        OkHttpClient client = new OkHttpClient.Builder().addInterceptor(chain -> {
            int call = calls.incrementAndGet();
            if (call == 1) {
                entered.countDown();
                try { if (!release.await(5, TimeUnit.SECONDS)) throw new IOException(); }
                catch (InterruptedException error) { throw new IOException(); }
                return response(chain, "{\"error\":{\"error_code\":6}}");
            }
            return response(chain, CATALOG);
        }).build();
        VkStickerRepository.CatalogCache cache = new VkStickerRepository.CatalogCache();
        VkStickerRepository.WarmupHub hub = new VkStickerRepository.WarmupHub();
        HttpUrl endpoint = HttpUrl.get("https://synthetic.invalid/");
        VkStickerRepository prefetch = new VkStickerRepository(client, endpoint, session::get, cache, () -> 100, hub);
        repository = new VkStickerRepository(client, endpoint, session::get, cache, () -> 100, hub);
        try {
            assertTrue(hub.start(prefetch)); assertTrue(entered.await(5, TimeUnit.SECONDS));
            Result<List<StickerPack>> first = new Result<>(); repository.load(first);
            release.countDown(); await(first); assertEquals(StickerError.RATE_LIMITED, first.error);
            Result<List<StickerPack>> again = new Result<>(); repository.load(again); await(again);
            assertEquals(StickerError.RATE_LIMITED, again.error); assertEquals(1, calls.get());
            Result<List<StickerPack>> retry = new Result<>(); repository.retry(retry); await(retry);
            assertNull(retry.error); assertEquals(2, calls.get());
        } finally { release.countDown(); hub.reset(); prefetch.close(); }
    }

    @Test public void prefetchDoesNotDeliverOldSessionOrCancelledWaiter() throws Exception {
        AtomicInteger calls = new AtomicInteger();
        CountDownLatch entered = new CountDownLatch(1), release = new CountDownLatch(1);
        OkHttpClient client = new OkHttpClient.Builder().addInterceptor(chain -> {
            calls.incrementAndGet(); entered.countDown();
            try { if (!release.await(5, TimeUnit.SECONDS)) throw new IOException(); }
            catch (InterruptedException error) { throw new IOException(); }
            return response(chain, CATALOG);
        }).build();
        VkStickerRepository.CatalogCache cache = new VkStickerRepository.CatalogCache();
        VkStickerRepository.WarmupHub hub = new VkStickerRepository.WarmupHub();
        HttpUrl endpoint = HttpUrl.get("https://synthetic.invalid/");
        VkStickerRepository prefetch = new VkStickerRepository(client, endpoint, session::get, cache, () -> 100, hub);
        repository = new VkStickerRepository(client, endpoint, session::get, cache, () -> 100, hub);
        try {
            assertTrue(hub.start(prefetch)); assertTrue(entered.await(5, TimeUnit.SECONDS));
            Result<List<StickerPack>> canceled = new Result<>(); repository.load(canceled).cancel();
            Result<List<StickerPack>> old = new Result<>(); repository.load(old);
            session.set(new VkStickerRepository.Credentials("new-token", "new-secret", "2", 11));
            release.countDown(); await(old); assertEquals(StickerError.AUTH, old.error);
            shadowOf(Looper.getMainLooper()).idle(); assertFalse(canceled.done); assertEquals(1, calls.get());
        } finally { release.countDown(); hub.reset(); prefetch.close(); }
    }

    @Test public void stalePanelSnapshotCannotCancelNewSessionPrefetch() throws Exception {
        AtomicInteger calls = new AtomicInteger();
        CountDownLatch entered = new CountDownLatch(1), release = new CountDownLatch(1);
        OkHttpClient client = new OkHttpClient.Builder().addInterceptor(chain -> {
            calls.incrementAndGet(); entered.countDown();
            try { if (!release.await(5, TimeUnit.SECONDS)) throw new IOException(); }
            catch (InterruptedException error) { throw new IOException(); }
            return response(chain, CATALOG);
        }).build();
        VkStickerRepository.Credentials old = session.get();
        session.set(new VkStickerRepository.Credentials("new-token", "new-secret", "2", 11));
        VkStickerRepository.CatalogCache cache = new VkStickerRepository.CatalogCache();
        VkStickerRepository.WarmupHub hub = new VkStickerRepository.WarmupHub();
        HttpUrl endpoint = HttpUrl.get("https://synthetic.invalid/");
        VkStickerRepository prefetch = new VkStickerRepository(client, endpoint, session::get, cache, () -> 100, hub);
        repository = new VkStickerRepository(client, endpoint, session::get, cache, () -> 100, hub);
        try {
            assertTrue(hub.start(prefetch)); assertTrue(entered.await(5, TimeUnit.SECONDS));
            Result<List<StickerPack>> stale = new Result<>();
            assertNull(hub.join(repository, stale, old, java.util.Locale.getDefault().getLanguage(), false));
            Result<List<StickerPack>> current = new Result<>(); repository.load(current);
            release.countDown(); await(current);
            assertNull(current.error); assertEquals(42, current.value.get(0).stickers.get(0).id);
            assertFalse(stale.done); assertEquals(1, calls.get());
        } finally { release.countDown(); hub.reset(); prefetch.close(); }
    }

    private static Response streamedResponse(okhttp3.Interceptor.Chain chain, long padding) {
        byte[] prefix = "{\"response\":{\"ignored\":[".getBytes(java.nio.charset.StandardCharsets.UTF_8);
        byte[] suffix = "\"\"],\"items\":[{\"id\":7,\"stickers\":[{\"sticker_id\":42}]}]}}".getBytes(java.nio.charset.StandardCharsets.UTF_8);
        final long blockSize = 65539, blockCount = (padding + 65535) / 65536, paddedLength = blockCount * blockSize;
        java.io.InputStream body = new java.io.InputStream() {
            long position;
            @Override public int read() {
                if (position < prefix.length) return prefix[(int) position++] & 255;
                long offset = position++ - prefix.length;
                if (offset < paddedLength) {
                    int within = (int) (offset % blockSize);
                    return within == 0 || within == 65537 ? '"' : within == 65538 ? ',' : 'x';
                }
                offset -= paddedLength;
                return offset < suffix.length ? suffix[(int) offset] & 255 : -1;
            }
        };
        ResponseBody source = new ResponseBody() {
            final okio.BufferedSource stream = okio.Okio.buffer(okio.Okio.source(body));
            @Override public MediaType contentType() { return MediaType.get("application/json"); }
            @Override public long contentLength() { return -1; }
            @Override public okio.BufferedSource source() { return stream; }
        };
        return new Response.Builder().request(chain.request()).protocol(Protocol.HTTP_1_1)
                .code(200).message("Synthetic").body(source).build();
    }

    private static Response response(okhttp3.Interceptor.Chain chain, String body) {
        return new Response.Builder().request(chain.request()).protocol(Protocol.HTTP_1_1).code(200).message("Synthetic")
                .body(ResponseBody.create(MediaType.get("application/json"), body)).build();
    }
    private static String field(FormBody form, String name) {
        for (int i = 0; i < form.size(); i++) if (name.equals(form.name(i))) return form.value(i); return null;
    }
    private static void await(Result<?> result) throws Exception {
        for (int i = 0; i < 500 && !result.done; i++) { Thread.sleep(10); shadowOf(Looper.getMainLooper()).idle(); }
        assertTrue("callback timed out", result.done);
    }
    private static final class Result<T> implements StickerRepository.Callback<T> {
        boolean done; T value; StickerError error; StickerDiagnostic diagnostic;
        @Override public void success(T value) { this.value = value; done = true; }
        @Override public void error(StickerError error) { this.error = error; done = true; }
        @Override public void error(StickerError error, StickerDiagnostic diagnostic) {
            this.diagnostic = diagnostic; error(error);
        }
    }
}
