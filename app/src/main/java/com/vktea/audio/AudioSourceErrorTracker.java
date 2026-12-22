package com.vktea.audio;

import android.os.SystemClock;

import androidx.media3.datasource.HttpDataSource;

import java.io.IOException;
import java.util.WeakHashMap;

/** Associates an actual child-source load exception with its source without exposing URLs. */
final class AudioSourceErrorTracker {
    private static final int LIMIT = 32;
    private static final long MAX_AGE_MS = 30_000;
    // InvalidResponseCodeException is final and uses Object identity equality.
    // Weak keys avoid keeping signed request URIs alive after Media3 releases an error.
    private final WeakHashMap<Throwable, Failure> failures = new WeakHashMap<>();

    synchronized void record(String mediaId, SourceKey source, long session, IOException error) {
        if (!(error instanceof HttpDataSource.InvalidResponseCodeException)) return;
        int status = ((HttpDataSource.InvalidResponseCodeException) error).responseCode;
        // A CDN can reject an expired signed resource with either status. Neither
        // proves expiry; the player applies a shared, one-attempt recovery budget.
        if (status != 403 && status != 404) return;
        Failure old = failures.get(error);
        if (old != null) {
            if (old.source != source) old.ambiguous = true;
            return;
        }
        if (failures.size() >= LIMIT) failures.clear();
        failures.put(error, new Failure(mediaId, source, session, SystemClock.elapsedRealtime()));
    }

    synchronized Failure consume(Throwable error, long session) {
        for (int depth = 0; error != null && depth < 20; depth++) {
            Failure match = failures.remove(error);
            if (match != null) {
                long age = SystemClock.elapsedRealtime() - match.time;
                return !match.ambiguous && match.session == session && age >= 0 && age <= MAX_AGE_MS
                        ? match : null;
            }
            Throwable next = error.getCause();
            if (next == error) break;
            error = next;
        }
        return null;
    }

    synchronized void clear() { failures.clear(); }

    static final class SourceKey {
        private boolean armed;
        private long expectedSession;

        synchronized void arm(long session) { armed = true; expectedSession = session; }

        synchronized boolean allowPrepare(long session) {
            if (!armed) return true;
            armed = false;
            return expectedSession == session;
        }
    }

    static final class Failure {
        final String mediaId;
        final SourceKey source;
        final long session;
        final long time;
        boolean ambiguous;
        Failure(String mediaId, SourceKey source, long session, long time) {
            this.mediaId = mediaId;
            this.source = source;
            this.session = session;
            this.time = time;
        }
    }
}
