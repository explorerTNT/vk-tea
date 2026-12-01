package com.vktea.msg;

import org.json.JSONArray;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** Reduces one complete first page of conversations to a bounded high-water mark.
 * No message content, credentials, or personal identifiers beyond peer/message IDs are retained. */
final class MessageNotificationSnapshot {
    static final int PAGE_SIZE = 100;

    static final class State {
        final String accountFingerprint;
        final long maxMessageId;
        State(String accountFingerprint, long maxMessageId) {
            if (accountFingerprint == null || accountFingerprint.isEmpty() || maxMessageId < 0)
                throw new IllegalArgumentException("Invalid snapshot state");
            this.accountFingerprint = accountFingerprint;
            this.maxMessageId = maxMessageId;
        }
    }

    static final class Candidate {
        final long messageId;
        final long peerId;
        Candidate(long messageId, long peerId) { this.messageId = messageId; this.peerId = peerId; }
    }

    static final class Result {
        final State state;
        final List<Candidate> notifications;
        Result(State state, List<Candidate> notifications) {
            this.state = state;
            this.notifications = Collections.unmodifiableList(new ArrayList<>(notifications));
        }
    }

    private MessageNotificationSnapshot() { }

    /** Caller must verify its captured session and durably commit the returned state before posting. */
    static Result evaluate(String accountFingerprint, State previous, JSONObject root) {
        if (accountFingerprint == null || accountFingerprint.isEmpty()) throw invalid();
        JSONObject data = root == null ? null : root.optJSONObject("response");
        JSONArray items = data == null ? null : data.optJSONArray("items");
        long count = integer(data, "count");
        if (count < 0 || items == null || items.length() > PAGE_SIZE
                || items.length() > count || items.length() < Math.min(count, PAGE_SIZE)) throw invalid();

        boolean baseline = previous == null || !accountFingerprint.equals(previous.accountFingerprint);
        long oldMax = baseline ? 0 : previous.maxMessageId;
        long newMax = oldMax;
        Map<Long, Long> ownersById = new HashMap<>();
        Map<Long, Row> latestByPeer = new LinkedHashMap<>();
        for (int i = 0; i < items.length(); i++) {
            JSONObject row = items.optJSONObject(i);
            JSONObject conversation = row == null ? null : row.optJSONObject("conversation");
            JSONObject peer = conversation == null ? null : conversation.optJSONObject("peer");
            JSONObject message = row == null ? null : row.optJSONObject("last_message");
            if (row == null || conversation == null || peer == null) throw invalid();
            long peerId = integer(peer, "id");
            long unread = conversation.has("unread_count") ? integer(conversation, "unread_count") : 0;
            if (peerId == 0 || peerId == Long.MIN_VALUE || unread < 0) throw invalid();
            if (message == null) {
                if (row.has("last_message")) throw invalid();
                long id = integer(conversation, "last_message_id");
                if (id < 0) throw invalid();
                if (id > 0) {
                    Long existingOwner = ownersById.putIfAbsent(id, peerId);
                    if (existingOwner != null && existingOwner != peerId) throw invalid();
                    Row prior = latestByPeer.get(peerId);
                    if (prior == null || id >= prior.id) latestByPeer.put(peerId, new Row(id, true, 0));
                    newMax = Math.max(newMax, id);
                }
                continue;
            }
            long id = integer(message, "id");
            if (id <= 0 || message.has("peer_id") && integer(message, "peer_id") != peerId) throw invalid();
            if (conversation.has("last_message_id") && integer(conversation, "last_message_id") != id) throw invalid();
            if (conversation.has("in_read")) {
                long read = integer(conversation, "in_read");
                if (read < 0) throw invalid();
                if (id <= read) unread = 0;
            }
            Boolean outgoing = outgoing(message);
            if (outgoing == null) throw invalid();
            Long existingOwner = ownersById.putIfAbsent(id, peerId);
            if (existingOwner != null && existingOwner != peerId) throw invalid();
            Row prior = latestByPeer.get(peerId);
            if (prior != null && prior.id == id && (prior.outgoing != outgoing || prior.unread != unread))
                throw invalid();
            if (prior == null || id > prior.id) latestByPeer.put(peerId, new Row(id, outgoing, unread));
            newMax = Math.max(newMax, id);
        }

        List<Candidate> candidates = new ArrayList<>();
        if (!baseline) for (Map.Entry<Long, Row> entry : latestByPeer.entrySet()) {
            Row row = entry.getValue();
            if (row.id > oldMax && !row.outgoing && row.unread > 0)
                candidates.add(new Candidate(row.id, entry.getKey()));
        }
        return new Result(new State(accountFingerprint, newMax), candidates);
    }

    private static long integer(JSONObject value, String key) {
        Object raw = value == null ? null : value.opt(key);
        if (!(raw instanceof Number)) throw invalid();
        Number number = (Number) raw;
        long parsed = number.longValue();
        double numeric = number.doubleValue();
        if (!Double.isFinite(numeric) || numeric != (double) parsed) throw invalid();
        return parsed;
    }

    private static Boolean outgoing(JSONObject message) {
        Object raw = message.opt("out");
        if (raw instanceof Boolean) return (Boolean) raw;
        if (!(raw instanceof Number)) return null;
        long n = integer(message, "out");
        return n == 0 ? false : n == 1 ? true : null;
    }

    private static IllegalArgumentException invalid() { return new IllegalArgumentException("Invalid conversation snapshot"); }

    private static final class Row {
        final long id;
        final boolean outgoing;
        final long unread;
        Row(long id, boolean outgoing, long unread) { this.id = id; this.outgoing = outgoing; this.unread = unread; }
    }
}
