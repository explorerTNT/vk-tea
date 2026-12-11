package com.vktea.feed;

import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;

/** Serializes batches; each batch has its own bounded workers and security snapshot. */
final class PostPhotoQueue {
    private final ThreadPoolExecutor executor;
    PostPhotoQueue(int capacity) {
        executor = new ThreadPoolExecutor(1, 1, 0, TimeUnit.MILLISECONDS, new ArrayBlockingQueue<>(capacity), r -> {
            Thread thread = new Thread(r, "vk-tea-photo-batch"); thread.setDaemon(true); return thread;
        });
    }
    boolean submit(Runnable task) {
        try { executor.execute(task); return true; }
        catch (RejectedExecutionException full) { return false; }
    }
    void closeForTest() { executor.shutdownNow(); }
}
