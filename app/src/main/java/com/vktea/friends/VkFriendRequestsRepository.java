package com.vktea.friends;

import android.content.Context;
import com.vktea.api.VKApi;
import com.vktea.auth.Session;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicBoolean;
import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

/** Uses the same named VK execute method and fields as Coffee, without copying its implementation. */
final class VkFriendRequestsRepository implements FriendRequestsRepository {
    static final int PAGE_SIZE = 20;
    static final int MAX_TOTAL = 100_000;
    private final Context context;
    private boolean closed;

    VkFriendRequestsRepository(Context context) { this.context = context.getApplicationContext(); }

    @Override public FriendsRepository.Request load(int offset, Callback callback) {
        AtomicBoolean cancelled = new AtomicBoolean();
        Session.Snapshot snapshot = Session.snapshot(context);
        if (closed || offset < 0 || snapshot.token == null || snapshot.token.isEmpty()
                || snapshot.userId == null || snapshot.userId.isEmpty()) {
            if (!closed) callback.error(new FriendsError(FriendsError.Kind.AUTH));
            return () -> cancelled.set(true);
        }
        String params = "offset=" + offset + "&func_v=3&count=" + PAGE_SIZE
                + "&fields=online,photo_50,photo_100,photo_200";
        VKApi.get(context, "execute.getFriendRequestsMaterial", params, new VKApi.Callback() {
            private boolean current() {
                Session.Snapshot now = Session.snapshot(context);
                return !closed && !cancelled.get() && now.generation == snapshot.generation
                        && snapshot.userId.equals(now.userId) && now.token != null && !now.token.isEmpty();
            }
            @Override public void success(JSONObject response) {
                if (!current()) return;
                Page page;
                try { page = parse(response, offset); }
                catch (JSONException | RuntimeException ignored) { callback.error(new FriendsError(FriendsError.Kind.MALFORMED)); return; }
                callback.success(page);
            }
            @Override public void error(Exception failure) {
                if (!current()) return;
                callback.error(new FriendsError(failure instanceof java.io.IOException ? FriendsError.Kind.NETWORK
                        : failure instanceof VKApi.SessionChangedException ? FriendsError.Kind.AUTH : FriendsError.Kind.API));
            }
        });
        return () -> cancelled.set(true);
    }

    static Page parse(JSONObject root, int offset) throws JSONException {
        JSONObject response = root.getJSONObject("response");
        int total = response.optInt("count", -1);
        JSONArray items = response.getJSONArray("items");
        JSONArray profiles = response.optJSONArray("profiles");
        if (total < 0 || total > MAX_TOTAL || items.length() > PAGE_SIZE
                || offset < 0 || (long) offset + items.length() > MAX_TOTAL
                || (items.length() == 0 && offset < total)
                || (items.length() > 0 && profiles == null)) throw new JSONException("Invalid requests page");
        Map<Long, Friend> byId = new HashMap<>();
        if (profiles != null) for (int i = 0; i < profiles.length(); i++) {
            Friend friend = Friend.parse(profiles.optJSONObject(i));
            if (friend != null) byId.put(friend.id, friend);
        }
        LinkedHashMap<Long, Friend> selected = new LinkedHashMap<>();
        for (int i = 0; i < items.length(); i++) {
            JSONObject row = items.optJSONObject(i);
            long id = row == null ? 0 : row.optLong("user_id", 0);
            if (id <= 0) throw new JSONException("Invalid request row");
            Friend friend = byId.get(id);
            // VK can omit or deactivate a profile; count its raw slot without inventing a person.
            if (friend != null) selected.putIfAbsent(id, friend);
        }
        List<Friend> result = Collections.unmodifiableList(new ArrayList<>(selected.values()));
        return new Page(result, total, items.length());
    }
    @Override public void close() { closed = true; }
}
