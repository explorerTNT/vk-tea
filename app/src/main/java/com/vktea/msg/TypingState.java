package com.vktea.msg;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** Typing indicator state of one open dialog. No Android dependencies, so the timing rules are unit tested. */
public final class TypingState {
    /** Coffee: a user stops being shown as typing 7 seconds after the last signal. */
    public static final long EXPIRY_MS = 7000L;
    /** Coffee: own status goes out at most once per 5 seconds. */
    public static final long SEND_INTERVAL_MS = 5000L;

    public interface Clock { long now(); }

    private final Clock clock;
    private final Map<Integer, Long> until = new LinkedHashMap<>();
    private long lastSent = Long.MIN_VALUE;

    public TypingState(Clock clock) { this.clock = clock; }

    /** True when the user was not shown as typing before this signal. */
    public boolean touch(int userId) {
        expire();
        boolean fresh = !until.containsKey(userId);
        until.put(userId, clock.now() + EXPIRY_MS);
        return fresh;
    }

    /** True when the user was shown as typing. */
    public boolean stop(int userId) { return until.remove(userId) != null; }

    /** Drops stale entries; true when at least one was dropped. */
    public boolean expire() {
        long now = clock.now();
        boolean changed = false;
        for (Map.Entry<Integer, Long> entry : new ArrayList<>(until.entrySet())) {
            if (entry.getValue() <= now) {
                until.remove(entry.getKey());
                changed = true;
            }
        }
        return changed;
    }

    public boolean isTyping() { expire(); return !until.isEmpty(); }

    public List<Integer> users() {
        expire();
        return new ArrayList<>(until.keySet());
    }

    /** Milliseconds until the next entry expires, or -1 when nobody is typing. */
    public long nextExpiry() {
        long best = -1;
        for (long value : until.values()) if (best < 0 || value < best) best = value;
        return best < 0 ? -1 : Math.max(0, best - clock.now());
    }

    public void clear() { until.clear(); }

    /** Consumes the send slot; false when the previous own signal was less than SEND_INTERVAL_MS ago. */
    public boolean readyToSend() {
        long now = clock.now();
        if (lastSent != Long.MIN_VALUE && (now < lastSent || now - lastSent < SEND_INTERVAL_MS)) {
            if (now < lastSent) lastSent = now;
            return false;
        }
        lastSent = now;
        return true;
    }

    /** Coffee: short first name plus the first letter of the last name; "?" when nothing is known. */
    public static String name(String firstName, String lastName) {
        String first = firstName == null ? "" : firstName.trim();
        String last = lastName == null ? "" : lastName.trim();
        if (first.isEmpty() && last.isEmpty()) return "?";
        if (first.length() > 16) first = first.substring(0, 16);
        return last.isEmpty() ? first : first + " " + last.charAt(0) + ".";
    }
}
