package com.vktea.feed;

import static org.junit.Assert.*;

import android.content.Context;
import android.net.Uri;

import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.annotation.Config;

import java.io.IOException;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;

@RunWith(RobolectricTestRunner.class)
@Config(sdk = 29)
public class PostPhotoBatchTest {
    private ExecutorService workers, coordinator;
    private Context context;

    @Before public void setup() {
        context = RuntimeEnvironment.getApplication();
        workers = Executors.newFixedThreadPool(2);
        coordinator = Executors.newSingleThreadExecutor();
    }
    @After public void close() { workers.shutdownNow(); coordinator.shutdownNow(); }

    @Test public void collectsPostAndRepostOnceByIdentityAndUrl() {
        Post post = post(new ArrayList<>(Arrays.asList("https://example.test/a", "https://example.test/b", "https://example.test/a")));
        post.photoDetails.add(photo("https://example.test/a", 1));
        post.photoDetails.add(photo("https://example.test/b", 2));
        post.repostPhotos.addAll(Arrays.asList("https://example.test/a2", "https://example.test/c", "", "https://example.test/b"));
        post.repostPhotoDetails.add(photo("https://example.test/a2", 1));
        post.repostPhotoDetails.add(photo("https://example.test/c", 3));
        assertEquals(Arrays.asList("https://example.test/a", "https://example.test/b", "https://example.test/c"),
                PostPhotoBatch.sources(post));
        assertTrue(PostPhotoBatchUi.hasPhotos(post));
        assertTrue("A wall post can be resolved even when its feed preview has no photos", PostPhotoBatchUi.hasPhotos(post(Collections.emptyList())));
        Post unidentified = new Post(0, "", null, "", 0, Collections.emptyList(), 0, 0, 0, 0,
                false, Post.TYPE_PHOTO, 0, 0);
        assertFalse(PostPhotoBatchUi.hasPhotos(unidentified));
    }

    @Test public void partialErrorsDoNotStopRemainingOriginals() {
        List<String> sources = Arrays.asList("one", "bad", "three");
        PostPhotoBatch.Result result = PostPhotoBatch.run(context, sources, () -> {}, (ctx, source, check) -> {
            check.check();
            if (source.equals("bad")) throw new IOException("private URL must not be surfaced");
            return Uri.parse("content://synthetic/" + source);
        }, workers);
        assertEquals(3, result.total);
        assertEquals(2, result.saved);
        assertEquals(1, result.failed);
        assertFalse(result.cancelled);
    }

    @Test public void aNewSessionInvalidatesCapturedBatchGuard() throws Exception {
        com.vktea.auth.Session.save(context, "synthetic-token-one", "1");
        try {
            long session = com.vktea.auth.Session.generation();
            PhotoExports.Check check = PostPhotoBatchUi.sessionCheck(context, session, () -> {});
            check.check();
            com.vktea.auth.Session.save(context, "synthetic-token-two", "1");
            try {
                check.check();
                fail("Session replacement must cancel the old batch");
            } catch (IOException expected) {
                assertEquals("Photo batch cancelled", expected.getMessage());
            }
        } finally { com.vktea.auth.Session.clear(context); }
    }

    @Test public void onlyTwoWorkersRunAndLockCancelsTheRest() throws Exception {
        CountDownLatch entered = new CountDownLatch(2), release = new CountDownLatch(1);
        AtomicBoolean valid = new AtomicBoolean(true);
        AtomicInteger started = new AtomicInteger(), active = new AtomicInteger(), max = new AtomicInteger();
        PhotoExports.Check check = () -> { if (!valid.get()) throw new IOException("cancelled"); };
        Future<PostPhotoBatch.Result> future = coordinator.submit(() -> PostPhotoBatch.run(context,
                Arrays.asList("one", "two", "three", "four"), check, (ctx, source, guard) -> {
                    started.incrementAndGet();
                    int now = active.incrementAndGet(); max.accumulateAndGet(now, Math::max);
                    entered.countDown();
                    try { if (!release.await(5, TimeUnit.SECONDS)) throw new IOException("timeout"); }
                    catch (InterruptedException stopped) { Thread.currentThread().interrupt(); throw new IOException("cancelled"); }
                    finally { active.decrementAndGet(); }
                    guard.check();
                    return Uri.parse("content://synthetic/saved");
                }, workers));
        try {
            assertTrue(entered.await(5, TimeUnit.SECONDS));
            valid.set(false);
        } finally { release.countDown(); }
        PostPhotoBatch.Result result = future.get(5, TimeUnit.SECONDS);
        assertEquals(2, started.get());
        assertEquals(2, max.get());
        assertEquals(0, result.saved);
        assertEquals(0, result.failed);
        assertTrue(result.cancelled);
    }

    private static Post post(List<String> urls) {
        return new Post(1, "Автор", null, "", 0, urls, 0, 0, 0, 0, false, Post.TYPE_POST, 1, 2);
    }
    private static ViewerPhoto photo(String url, long id) {
        return new ViewerPhoto(url, id, 42, "", 0, 0, 0, false, false, false, false);
    }
}
