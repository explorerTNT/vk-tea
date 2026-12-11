package com.vktea.feed;

import android.content.Context;
import android.net.Uri;

import java.io.IOException;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;

/** A bounded batch of original-photo exports; this class never logs source URLs. */
final class PostPhotoBatch {
    interface Exporter { Uri save(Context context, String source, PhotoExports.Check check) throws IOException; }
    static final class Result {
        final int total, saved, failed;
        final boolean cancelled;
        Result(int total, int saved, int failed, boolean cancelled) {
            this.total = total; this.saved = saved; this.failed = failed; this.cancelled = cancelled;
        }
    }
    private PostPhotoBatch() { }

    static List<String> sources(Post post) {
        List<String> result = new ArrayList<>();
        if (post == null) return result;
        Set<String> urls = new HashSet<>(), identities = new HashSet<>();
        collect(result, urls, identities, post.photoUrls, post.photoDetails);
        collect(result, urls, identities, post.repostPhotos, post.repostPhotoDetails);
        return result;
    }

    private static void collect(List<String> result, Set<String> urls, Set<String> identities,
                                List<String> values, List<ViewerPhoto> details) {
        if (values == null) return;
        for (int i = 0; i < values.size(); i++) {
            String raw = values.get(i);
            if (raw == null || raw.trim().isEmpty()) continue;
            String url = raw.trim();
            ViewerPhoto info = details != null && i < details.size() ? details.get(i) : null;
            String identity = info != null && info.hasIdentity() && url.equals(info.url.trim())
                    ? info.ownerId + "_" + info.id : "";
            boolean duplicate = !urls.add(url);
            if (!identity.isEmpty() && !identities.add(identity)) duplicate = true;
            if (!duplicate) result.add(url);
        }
    }

    static Result run(Context context, List<String> sources, PhotoExports.Check check,
                      Exporter exporter, ExecutorService pool) {
        AtomicInteger next = new AtomicInteger(), saved = new AtomicInteger(), failed = new AtomicInteger();
        AtomicBoolean cancelled = new AtomicBoolean();
        int workers = Math.min(2, sources.size());
        CountDownLatch done = new CountDownLatch(workers);
        for (int worker = 0; worker < workers; worker++) {
            try {
                pool.execute(() -> {
                    try {
                        while (!cancelled.get()) {
                            int index = next.getAndIncrement();
                            if (index >= sources.size()) break;
                            try { check.check(); }
                            catch (Exception invalid) { cancelled.set(true); break; }
                            if (cancelled.get()) break;
                            try {
                                exporter.save(context, sources.get(index), check);
                                saved.incrementAndGet();
                            } catch (Exception error) {
                                try { check.check(); failed.incrementAndGet(); }
                                catch (Exception invalid) { cancelled.set(true); }
                            }
                        }
                    } finally { done.countDown(); }
                });
            } catch (RuntimeException rejected) {
                cancelled.set(true);
                done.countDown();
            }
        }
        boolean interrupted = false;
        while (true) {
            try { done.await(); break; }
            catch (InterruptedException stopped) { cancelled.set(true); interrupted = true; }
        }
        try { check.check(); } catch (Exception invalid) { cancelled.set(true); }
        if (interrupted) Thread.currentThread().interrupt();
        return new Result(sources.size(), saved.get(), failed.get(), cancelled.get());
    }
}
