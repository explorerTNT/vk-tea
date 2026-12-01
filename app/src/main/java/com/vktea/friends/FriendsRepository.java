package com.vktea.friends;

import android.content.Context;
import java.util.List;

/** Read-only complete-list loading. Callbacks run on main; cancellation suppresses delivery. */
public interface FriendsRepository extends AutoCloseable {
    interface Request { void cancel(); }
    interface Callback<T> { void success(T value); void error(FriendsError error); }
    static FriendsRepository create(Context context) { return new VkFriendsRepository(context.getApplicationContext()); }
    Request load(Callback<List<Friend>> callback);
    /** Optional capability for repository implementations without list support. */
    default Request loadLists(Callback<List<FriendList>> callback) { return unavailable(callback); }
    /** Loads the complete membership of one list belonging to the current account. */
    default Request loadList(long listId, Callback<List<Friend>> callback) { return unavailable(callback); }
    static <T> Request unavailable(Callback<T> callback) {
        java.util.concurrent.atomic.AtomicBoolean canceled = new java.util.concurrent.atomic.AtomicBoolean();
        new android.os.Handler(android.os.Looper.getMainLooper()).post(() -> {
            if (!canceled.get()) callback.error(new FriendsError(FriendsError.Kind.ACCESS));
        });
        return () -> canceled.set(true);
    }
    @Override void close();
}
