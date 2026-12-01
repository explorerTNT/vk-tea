package com.vktea.friends;

import static org.junit.Assert.*;
import static org.robolectric.Shadows.shadowOf;

import android.os.Looper;
import org.junit.After;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;
import org.robolectric.annotation.LooperMode;
import org.robolectric.util.ReflectionHelpers;

import java.time.Duration;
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
import okhttp3.Response;
import okhttp3.ResponseBody;

/** All transport is in-memory; no VK account, network or socket is used. */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 28)
@LooperMode(LooperMode.Mode.PAUSED)
public class VkFriendListsRepositoryTest {
    private final AtomicReference<VkFriendsRepository.Snapshot> session = new AtomicReference<>(
            new VkFriendsRepository.Snapshot("synthetic-token", "synthetic-secret", "41", 1));
    private final List<okhttp3.Request> requests = new CopyOnWriteArrayList<>();
    private VkFriendsRepository repository;

    @After public void cleanup() { if (repository != null) repository.close(); shadowOf(Looper.getMainLooper()).idle(); }

    @Test public void requestsExistingCatalogOnceAndPreservesSystemAndCustomNames() throws Exception {
        create(chain -> response(chain, "{\"response\":{\"count\":2,\"items\":[{\"id\":1,\"name\":\"Close\"},{\"id\":25,\"name\":\"Synthetic folder\"}]}}"));
        ListsResult result = new ListsResult(); repository.loadLists(result); await(() -> result.calls == 1);
        assertNull(result.error); assertEquals(2, result.rows.size()); assertEquals(25, result.rows.get(1).id);
        assertEquals("Synthetic folder", result.rows.get(1).name);
        okhttp3.Request request = requests.get(0);
        assertEquals("/method/friends.getLists", request.url().encodedPath());
        assertEquals("41", request.url().queryParameter("user_id"));
        assertEquals("1", request.url().queryParameter("return_system"));
        assertNull(request.url().queryParameter("offset")); assertNull(request.url().queryParameter("count"));
        assertNotNull(request.url().queryParameter("sig"));
        try { result.rows.clear(); fail("List catalog must be immutable"); } catch (UnsupportedOperationException expected) { }
    }

    @Test public void selectedListPaginatesUsingRawOffsetsAndDoesNotPublishPartialResults() throws Exception {
        create(chain -> "0".equals(chain.request().url().queryParameter("offset"))
                ? response(chain, "{\"response\":{\"count\":3,\"items\":[{\"id\":7,\"first_name\":\"First\"},null]}}")
                : response(chain, "{\"response\":{\"count\":3,\"items\":[{\"id\":8,\"first_name\":\"Second\"}]}}"));
        FriendsResult result = new FriendsResult(); FriendsRepository.Request operation = repository.loadList(25, result);
        await(() -> ReflectionHelpers.<Integer>getField(operation, "offset") == 2);
        assertEquals(0, result.calls); assertEquals("25", requests.get(0).url().queryParameter("list_id"));
        shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(350)); await(() -> result.calls == 1);
        assertNull(result.error); assertEquals(2, result.rows.size()); assertEquals("2", requests.get(1).url().queryParameter("offset"));
        assertEquals("25", requests.get(1).url().queryParameter("list_id"));
    }

    @Test public void zeroListIdRemainsDistinctFromAllFriendsAndIsSentToVk() throws Exception {
        create(chain -> "/method/friends.getLists".equals(chain.request().url().encodedPath())
                ? response(chain, "{\"response\":{\"count\":1,\"items\":[{\"id\":0,\"name\":\"Zero list\"}]}}")
                : response(chain, "{\"response\":{\"count\":1,\"items\":[{\"id\":7}]}}"));
        ListsResult lists = new ListsResult(); repository.loadLists(lists); await(() -> lists.calls == 1);
        assertNull(lists.error); assertEquals(0, lists.rows.get(0).id);
        FriendsResult zero = new FriendsResult(); repository.loadList(0, zero); await(() -> zero.calls == 1);
        assertNull(zero.error); assertEquals("0", requests.get(1).url().queryParameter("list_id"));
        FriendsResult all = new FriendsResult(); repository.load(all); await(() -> all.calls == 1);
        assertNull(all.error); assertNull(requests.get(2).url().queryParameter("list_id"));
    }

    @Test public void deniedCatalogReportsAccessWithoutPretendingItIsEmpty() throws Exception {
        create(chain -> response(chain, "{\"error\":{\"error_code\":15}}"));
        ListsResult result = new ListsResult(); repository.loadLists(result); await(() -> result.calls == 1);
        assertNull(result.rows); assertEquals(FriendsError.Kind.ACCESS, result.error.kind);
        assertNull(result.error.getCause());
    }

    @Test public void changedPageCountReturnsErrorInsteadOfPartialMembership() throws Exception {
        create(chain -> "0".equals(chain.request().url().queryParameter("offset"))
                ? response(chain, "{\"response\":{\"count\":3,\"items\":[{\"id\":7}]}}")
                : response(chain, "{\"response\":{\"count\":2,\"items\":[{\"id\":8}]}}"));
        FriendsResult result = new FriendsResult(); FriendsRepository.Request operation = repository.loadList(25, result);
        await(() -> ReflectionHelpers.<Integer>getField(operation, "offset") == 1);
        shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(350)); await(() -> result.calls == 1);
        assertNull(result.rows); assertEquals(FriendsError.Kind.MALFORMED, result.error.kind);
    }

    @Test public void truncatedAndDuplicateCatalogAreRejected() throws Exception {
        create(chain -> response(chain, "{\"response\":{\"count\":2,\"items\":[{\"id\":1,\"name\":\"Only\"}]}}"));
        ListsResult result = new ListsResult(); repository.loadLists(result); await(() -> result.calls == 1);
        assertEquals(FriendsError.Kind.MALFORMED, result.error.kind);
    }

    @Test public void duplicateIdsAndNullNamesDoNotProduceMisleadingCatalog() throws Exception {
        AtomicInteger responses = new AtomicInteger();
        create(chain -> responses.getAndIncrement() == 0
                ? response(chain, "{\"response\":{\"count\":2,\"items\":[{\"id\":1,\"name\":\"A\"},{\"id\":1,\"name\":\"B\"}]}}")
                : response(chain, "{\"response\":{\"count\":1,\"items\":[{\"id\":2,\"name\":null}]}}"));
        ListsResult duplicate = new ListsResult(); repository.loadLists(duplicate); await(() -> duplicate.calls == 1);
        assertNull(duplicate.rows); assertEquals(FriendsError.Kind.MALFORMED, duplicate.error.kind);
        ListsResult missingName = new ListsResult(); repository.loadLists(missingName); await(() -> missingName.calls == 1);
        assertNull(missingName.rows); assertEquals(FriendsError.Kind.MALFORMED, missingName.error.kind);
    }

    @Test public void canceledOrChangedGenerationDoesNotExposeOldCatalogAfterAba() throws Exception {
        CountDownLatch inFlight = new CountDownLatch(1), release = new CountDownLatch(1);
        create(chain -> {
            inFlight.countDown();
            try { if (!release.await(3, TimeUnit.SECONDS)) throw new java.io.IOException("Timeout"); }
            catch (InterruptedException e) { Thread.currentThread().interrupt(); throw new java.io.IOException(); }
            return response(chain, "{\"response\":{\"count\":1,\"items\":[{\"id\":1,\"name\":\"Old\"}]}}");
        });
        ListsResult result = new ListsResult(); repository.loadLists(result);
        shadowOf(Looper.getMainLooper()).idle(); assertTrue(inFlight.await(2, TimeUnit.SECONDS));
        session.set(new VkFriendsRepository.Snapshot("other", "", "42", 2));
        session.set(new VkFriendsRepository.Snapshot("synthetic-token", "synthetic-secret", "41", 3));
        release.countDown(); await(() -> result.calls == 1);
        assertNull(result.rows); assertEquals(FriendsError.Kind.AUTH, result.error.kind);
    }

    @Test public void cancellationAndInvalidIdNeverMakeARequest() throws Exception {
        create(chain -> response(chain, "{\"response\":{\"count\":0,\"items\":[]}}"));
        ListsResult canceled = new ListsResult(); repository.loadLists(canceled).cancel();
        FriendsResult invalid = new FriendsResult(); repository.loadList(-1, invalid);
        await(() -> invalid.calls == 1); assertEquals(0, canceled.calls); assertEquals(0, requests.size());
        assertEquals(FriendsError.Kind.MALFORMED, invalid.error.kind);
    }

    private void create(Interceptor transport) {
        OkHttpClient client = new OkHttpClient.Builder().addInterceptor(chain -> {
            requests.add(chain.request()); return transport.intercept(chain);
        }).build();
        repository = new VkFriendsRepository(client, HttpUrl.get("https://synthetic-friends.invalid/"), session::get);
    }
    private static Response response(Interceptor.Chain chain, String body) {
        return new Response.Builder().request(chain.request()).protocol(Protocol.HTTP_1_1).code(200)
                .message("Synthetic").body(ResponseBody.create(body, MediaType.get("application/json"))).build();
    }
    private static void await(BooleanSupplier condition) throws Exception {
        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(5);
        while (!condition.getAsBoolean() && System.nanoTime() < deadline) {
            shadowOf(Looper.getMainLooper()).idle(); Thread.sleep(1);
        }
        assertTrue("Expected bounded synthetic callback", condition.getAsBoolean());
    }
    private static final class ListsResult implements FriendsRepository.Callback<List<FriendList>> {
        List<FriendList> rows; FriendsError error; int calls;
        @Override public void success(List<FriendList> value) { rows = value; calls++; }
        @Override public void error(FriendsError failure) { error = failure; calls++; }
    }
    private static final class FriendsResult implements FriendsRepository.Callback<List<Friend>> {
        List<Friend> rows; FriendsError error; int calls;
        @Override public void success(List<Friend> value) { rows = value; calls++; }
        @Override public void error(FriendsError failure) { error = failure; calls++; }
    }
}
