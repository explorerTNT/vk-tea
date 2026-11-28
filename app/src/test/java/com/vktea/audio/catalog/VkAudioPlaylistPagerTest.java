package com.vktea.audio.catalog;

import static org.junit.Assert.*;

import org.junit.Test;

import com.vktea.auth.Session;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;

public class VkAudioPlaylistPagerTest {
    @Test public void advancesByServerRowsAndDeduplicatesPlaylistIdentity() {
        FakeLoader loader = new FakeLoader();
        VkAudioPlaylistPager pager = pager(loader, new AtomicLong(1));
        pager.loadNext();
        pager.loadNext();
        assertEquals(Arrays.asList(0), loader.offsets);
        loader.success(0, new VkAudioPlaylistPage(5, 3,
                Arrays.asList(row(1, 1), row(1, 2))));
        assertEquals(3, pager.state().nextOffset);
        assertTrue(pager.state().hasMore);
        pager.loadNext();
        assertEquals(Arrays.asList(0, 3), loader.offsets);
        loader.success(1, new VkAudioPlaylistPage(5, 2,
                Arrays.asList(row(1, 2), row(2, 2))));
        assertEquals(3, pager.state().items.size());
        assertFalse(pager.state().hasMore);
    }

    @Test public void failedPageRetainsItemsAndExplicitRetryUsesSameOffset() {
        FakeLoader loader = new FakeLoader();
        VkAudioPlaylistPager pager = pager(loader, new AtomicLong(1));
        pager.loadNext();
        loader.success(0, new VkAudioPlaylistPage(200, 100, Collections.singletonList(row(1, 1))));
        pager.loadNext();
        loader.callbacks.get(1).onError(new VkAudioError(VkAudioError.Kind.NETWORK));
        assertEquals(1, pager.state().items.size());
        assertEquals(VkAudioError.Kind.NETWORK, pager.state().error.kind);
        pager.loadNext();
        assertEquals(Arrays.asList(0, 100, 100), loader.offsets);
        loader.success(2, new VkAudioPlaylistPage(100, 0, Collections.emptyList()));
        assertFalse(pager.state().hasMore);
        assertEquals(1, pager.state().items.size());
    }

    @Test public void prematureEmptyPageIsRetryableErrorWithoutDroppingPreviousRows() {
        FakeLoader loader = new FakeLoader();
        VkAudioPlaylistPager pager = pager(loader, new AtomicLong(1));
        pager.loadNext();
        loader.success(0, new VkAudioPlaylistPage(200, 100, Collections.singletonList(row(1, 1))));
        pager.loadNext();
        loader.success(1, new VkAudioPlaylistPage(200, 0, Collections.emptyList()));
        assertEquals(VkAudioError.Kind.MALFORMED_RESPONSE, pager.state().error.kind);
        assertTrue(pager.state().hasMore);
        assertEquals(1, pager.state().items.size());
        assertEquals(Arrays.asList(0, 100), loader.offsets);
        pager.loadNext();
        assertEquals(Arrays.asList(0, 100, 100), loader.offsets);
    }

    @Test public void missingTotalUsesRawPageSizeAndEmptyPageStops() {
        FakeLoader loader = new FakeLoader();
        VkAudioPlaylistPager pager = pager(loader, new AtomicLong(1));
        pager.loadNext();
        loader.success(0, new VkAudioPlaylistPage(-1, 100, Collections.emptyList()));
        assertTrue(pager.state().hasMore);
        pager.loadNext();
        loader.success(1, new VkAudioPlaylistPage(-1, 0, Collections.emptyList()));
        assertFalse(pager.state().hasMore);
    }

    @Test public void accountChangeDiscardsRowsAndLateCallbacks() {
        FakeLoader loader = new FakeLoader();
        AtomicLong session = new AtomicLong(1);
        VkAudioPlaylistPager pager = pager(loader, session);
        pager.loadNext();
        loader.success(0, new VkAudioPlaylistPage(200, 100, Collections.singletonList(row(1, 1))));
        pager.loadNext();
        session.incrementAndGet();
        pager.invalidateSession();
        assertTrue(loader.requests.get(1).canceled);
        loader.success(1, new VkAudioPlaylistPage(200, 100, Collections.singletonList(row(1, 2))));
        assertTrue(pager.state().items.isEmpty());
        assertTrue(pager.state().sessionChanged);
        assertFalse(pager.state().hasMore);
    }

    @Test public void closeCancelsRequestAndRejectsLateCallbacks() {
        FakeLoader loader = new FakeLoader();
        VkAudioPlaylistPager pager = pager(loader, new AtomicLong(1));
        pager.loadNext();
        pager.close();
        assertTrue(loader.requests.get(0).canceled);
        loader.success(0, new VkAudioPlaylistPage(1, 1, Collections.singletonList(row(1, 1))));
        assertTrue(pager.state().items.isEmpty());
    }

    @Test public void synchronousFailureCanBeRetriedWithoutAutomaticLoop() {
        List<Integer> attempts = new ArrayList<>();
        VkAudioPlaylistPager pager = new VkAudioPlaylistPager((offset, count, callback) -> {
            attempts.add(offset);
            callback.onError(new VkAudioError(VkAudioError.Kind.NETWORK));
            return new FakeRequest();
        }, () -> 1L, ignored -> { });
        pager.loadNext();
        assertEquals(Arrays.asList(0), attempts);
        assertFalse(pager.state().loading);
        pager.loadNext();
        assertEquals(Arrays.asList(0, 0), attempts);
    }

    @Test public void sessionCannotChangeBetweenValidationAndStartingLoader() throws Exception {
        AtomicLong session = new AtomicLong(1);
        CountDownLatch started = new CountDownLatch(1);
        CountDownLatch changed = new CountDownLatch(1);
        AtomicReference<Thread> changer = new AtomicReference<>();
        AtomicReference<VkAudioRepository.Callback<VkAudioPlaylistPage>> callback = new AtomicReference<>();
        VkAudioPlaylistPager pager = new VkAudioPlaylistPager((offset, count, done) -> {
            assertTrue(Thread.holdsLock(Session.class));
            callback.set(done);
            Thread worker = new Thread(() -> {
                started.countDown();
                synchronized (Session.class) { session.incrementAndGet(); }
                changed.countDown();
            });
            changer.set(worker);
            worker.start();
            try {
                assertTrue(started.await(1, TimeUnit.SECONDS));
                assertFalse("Session change must wait until the request has captured credentials",
                        changed.await(100, TimeUnit.MILLISECONDS));
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                throw new AssertionError(e);
            }
            assertEquals(1, session.get());
            return new FakeRequest();
        }, session::get, ignored -> { });
        pager.loadNext();
        changer.get().join(1000);
        assertEquals(2, session.get());
        callback.get().onSuccess(new VkAudioPlaylistPage(1, 1, Collections.singletonList(row(1, 1))));
        assertTrue(pager.state().sessionChanged);
        assertTrue(pager.state().items.isEmpty());
        pager.close();
    }

    private static VkAudioPlaylistPager pager(FakeLoader loader, AtomicLong session) {
        return new VkAudioPlaylistPager(loader, session::get, ignored -> { });
    }
    private static VkAudioPlaylist row(long owner, long id) { return new VkAudioPlaylist(owner, id, "Playlist", ""); }
    private static final class FakeLoader implements VkAudioPlaylistPager.Loader {
        final List<Integer> offsets = new ArrayList<>();
        final List<VkAudioRepository.Callback<VkAudioPlaylistPage>> callbacks = new ArrayList<>();
        final List<FakeRequest> requests = new ArrayList<>();
        @Override public VkAudioRepository.Request load(int offset, int count, VkAudioRepository.Callback<VkAudioPlaylistPage> callback) {
            assertEquals(VkAudioPlaylistPager.PAGE_SIZE, count);
            offsets.add(offset); callbacks.add(callback);
            FakeRequest request = new FakeRequest(); requests.add(request); return request;
        }
        void success(int index, VkAudioPlaylistPage page) { callbacks.get(index).onSuccess(page); }
    }
    private static final class FakeRequest implements VkAudioRepository.Request {
        boolean canceled;
        @Override public void cancel() { canceled = true; }
        @Override public boolean isCanceled() { return canceled; }
    }
}
