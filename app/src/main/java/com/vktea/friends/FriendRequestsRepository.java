package com.vktea.friends;

import android.content.Context;
import java.util.List;

/** Incoming requests; offset advances by raw rows, not filtered profiles. */
public interface FriendRequestsRepository extends AutoCloseable {
    final class Page {
        public final List<Friend> items;
        public final int total, consumed;
        public Page(List<Friend> items, int total, int consumed) {
            this.items = items; this.total = total; this.consumed = consumed;
        }
    }
    interface Callback { void success(Page page); void error(FriendsError error); }
    interface ActionCallback { void success(); void error(FriendsError error); }
    default FriendsRepository.Request respond(long userId, boolean accept, ActionCallback callback) {
        callback.error(new FriendsError(FriendsError.Kind.API));
        return () -> { };
    }
    static FriendRequestsRepository create(Context context) {
        return new VkFriendRequestsRepository(context.getApplicationContext());
    }
    FriendsRepository.Request load(int offset, Callback callback);
    @Override void close();
}
