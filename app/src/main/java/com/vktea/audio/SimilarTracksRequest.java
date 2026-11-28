package com.vktea.audio;

import android.content.Context;
import android.content.Intent;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;

import androidx.annotation.Nullable;
import androidx.media3.common.MediaItem;

import com.vktea.MainActivity;
import com.vktea.auth.Session;

import java.util.UUID;

/** One-use, session-bound handoff; the track identity never enters an exported Intent. */
public final class SimilarTracksRequest {
    private static final String ACTION = "com.vktea.action.SIMILAR_TRACKS";
    private static final String TICKET = "com.vktea.extra.SIMILAR_TICKET";
    private static final long EXPIRY_MS = 60_000;
    private static Pending pending;
    private static final Runnable CLEAR_STALE = SimilarTracksRequest::clearStale;

    private SimilarTracksRequest() { }

    public static final class Claim {
        public final String targetAudio;
        public final long sessionGeneration;
        private Claim(String targetAudio, long sessionGeneration) {
            this.targetAudio = targetAudio;
            this.sessionGeneration = sessionGeneration;
        }
    }

    private static final class Pending {
        final String ticket;
        final Claim claim;
        final long expires;
        Pending(String ticket, Claim claim) {
            this.ticket = ticket;
            this.claim = claim;
            this.expires = SystemClock.elapsedRealtime() + EXPIRY_MS;
        }
    }

    public static boolean supports(@Nullable MediaItem item) { return VkAudioIds.isVk(item); }

    @Nullable public static Intent create(Context context, MediaItem item, long expectedSession) {
        String target = item == null ? null : VkAudioIds.apiId(item.mediaId);
        if (target == null) return null;
        synchronized (Session.class) {
            Session.Snapshot current = Session.snapshot(context);
            if (current.generation != expectedSession || current.token == null || current.token.isEmpty()
                    || current.userId == null || current.userId.isEmpty()) return null;
            String ticket = UUID.randomUUID().toString();
            synchronized (SimilarTracksRequest.class) {
                pending = new Pending(ticket, new Claim(target, current.generation));
            }
            Session.addChangeListener(CLEAR_STALE);
            new Handler(Looper.getMainLooper()).postDelayed(CLEAR_STALE, EXPIRY_MS + 1);
            return new Intent(context, MainActivity.class).setAction(ACTION).putExtra(TICKET, ticket)
                    .addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP | Intent.FLAG_ACTIVITY_SINGLE_TOP);
        }
    }

    @Nullable public static Claim consume(Context context, Intent intent) {
        if (intent == null || !ACTION.equals(intent.getAction())) return null;
        String ticket = intent.getStringExtra(TICKET);
        intent.removeExtra(TICKET);
        intent.setAction(null);
        synchronized (Session.class) {
            Session.Snapshot current = Session.snapshot(context);
            synchronized (SimilarTracksRequest.class) {
                Pending item = pending;
                if (item == null || ticket == null || !item.ticket.equals(ticket)) return null;
                pending = null;
                Session.removeChangeListener(CLEAR_STALE);
                if (SystemClock.elapsedRealtime() > item.expires || current.generation != item.claim.sessionGeneration
                        || current.token == null || current.token.isEmpty()
                        || current.userId == null || current.userId.isEmpty()) return null;
                return item.claim;
            }
        }
    }

    private static void clearStale() {
        synchronized (SimilarTracksRequest.class) {
            if (pending != null && (pending.claim.sessionGeneration != Session.generation()
                    || SystemClock.elapsedRealtime() > pending.expires)) pending = null;
            if (pending == null) Session.removeChangeListener(CLEAR_STALE);
        }
    }
}
