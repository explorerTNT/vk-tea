package com.vktea.feed;

import static org.junit.Assert.*;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import org.junit.Test;

public class PostPhotoQueueTest {
    @Test public void acceptsTheNextBatchAndRejectsOnlyWhenTheBoundedQueueIsFull() throws Exception {
        PostPhotoQueue queue = new PostPhotoQueue(1);
        CountDownLatch started = new CountDownLatch(1), release = new CountDownLatch(1), next = new CountDownLatch(1);
        try {
            assertTrue(queue.submit(() -> { started.countDown(); try { release.await(); } catch (InterruptedException stopped) { Thread.currentThread().interrupt(); } }));
            assertTrue(started.await(5, TimeUnit.SECONDS));
            assertTrue(queue.submit(next::countDown));
            assertFalse(queue.submit(() -> {}));
            release.countDown();
            assertTrue(next.await(5, TimeUnit.SECONDS));
        } finally { release.countDown(); queue.closeForTest(); }
    }
}
