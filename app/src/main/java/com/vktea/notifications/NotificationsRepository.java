package com.vktea.notifications;

import android.content.Context;

/** Notification requests; callbacks run on the main thread. */
public interface NotificationsRepository extends AutoCloseable {
    interface Request { void cancel(); }
    interface Callback<T> { void success(T value); void error(NotificationsError error); }
    static NotificationsRepository create(Context context) { return new VkNotificationsRepository(context.getApplicationContext()); }
    Request load(String startFrom, Callback<EventPage> callback);
    /** Empty filter means VK's default; nonempty values are checked by the implementation. */
    default Request load(String startFrom, String filters, Callback<EventPage> callback) {
        return load(startFrom, callback);
    }
    /** Explicitly marks all feedback notifications viewed; never retried by the repository. */
    default Request markViewed(long sessionGeneration, Callback<Boolean> callback) {
        callback.error(new NotificationsError(NotificationsError.Kind.API));
        return () -> { };
    }
    @Override void close();
}
