package com.vktea.audio;

import android.content.Context;
import android.content.Intent;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;

import androidx.annotation.Nullable;

import com.vktea.MainActivity;
import com.vktea.R;
import com.vktea.auth.Session;

import java.util.UUID;

/** One-use in-process handoff to an exported Activity. The search text never enters an Intent. */
public final class ArtistSearchRequest {
    private static final String ACTION = "com.vktea.action.SEARCH_ARTIST";
    private static final String TICKET = "com.vktea.extra.SEARCH_TICKET";
    private static final long EXPIRY_MS = 60_000;
    private static Pending pending;
    private static final Runnable CLEAR_STALE = ArtistSearchRequest::clearStale;

    private ArtistSearchRequest() { }

    public static final class Claim {
        public final String artist;
        public final long sessionGeneration;
        private Claim(String artist, long sessionGeneration) {
            this.artist = artist;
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

    @Nullable public static String usableArtist(Context context, @Nullable CharSequence raw) {
        if (raw == null) return null;
        String value = raw.toString().trim();
        if (value.isEmpty() || value.length() > 256
                || value.equalsIgnoreCase(context.getString(R.string.audio_unknown_artist))) return null;
        return value;
    }

    @Nullable public static Intent create(Context context, CharSequence raw, long expectedSession) {
        String artist = usableArtist(context, raw);
        if (artist == null) return null;
        synchronized (Session.class) {
            Session.Snapshot current = Session.snapshot(context);
            if (current.generation != expectedSession || current.token == null || current.token.isEmpty()
                    || current.userId == null || current.userId.isEmpty()) return null;
            String token = UUID.randomUUID().toString();
            synchronized (ArtistSearchRequest.class) {
                pending = new Pending(token, new Claim(artist, current.generation));
            }
            Session.addChangeListener(CLEAR_STALE);
            new Handler(Looper.getMainLooper()).postDelayed(CLEAR_STALE, EXPIRY_MS + 1);
            return new Intent(context, MainActivity.class).setAction(ACTION).putExtra(TICKET, token)
                    .addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP | Intent.FLAG_ACTIVITY_SINGLE_TOP);
        }
    }

    @Nullable public static Claim consume(Context context, Intent intent) {
        if (intent == null || !ACTION.equals(intent.getAction())) return null;
        String token = intent.getStringExtra(TICKET);
        intent.removeExtra(TICKET);
        intent.setAction(null);
        synchronized (Session.class) {
            Session.Snapshot current = Session.snapshot(context);
            synchronized (ArtistSearchRequest.class) {
                Pending item = pending;
                if (item == null || token == null || !item.ticket.equals(token)) return null;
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
        synchronized (ArtistSearchRequest.class) {
            if (pending != null && (pending.claim.sessionGeneration != Session.generation()
                    || SystemClock.elapsedRealtime() > pending.expires)) pending = null;
            if (pending == null) Session.removeChangeListener(CLEAR_STALE);
        }
    }
}
