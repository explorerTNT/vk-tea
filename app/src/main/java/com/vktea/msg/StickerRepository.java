package com.vktea.msg;

import android.content.Context;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/** Async, session-bound sticker operations. Callbacks arrive on the main thread. */
interface StickerRepository extends AutoCloseable {
    interface Callback<T> {
        void success(T value);
        void error(StickerError error);
        default void error(StickerError error, StickerDiagnostic diagnostic) { error(error); }
    }
    interface Request { void cancel(); }
    Request load(Callback<List<StickerPack>> callback);
    /** A user explicitly requested another attempt after an earlier error. */
    default Request retry(Callback<List<StickerPack>> callback) { return load(callback); }
    Request send(long peerId, long stickerId, int randomId, Callback<Long> callback);
    @Override void close();
    static StickerRepository create(Context context) { return new VkStickerRepository(context.getApplicationContext()); }
}

/** Only fixed labels and an optional bounded numeric code; never store response text or request data. */
final class StickerDiagnostic {
    enum Endpoint { EXECUTE, PRODUCTS }
    enum Stage { NETWORK, HTTP, EMPTY_BODY, BODY_LIMIT, RESPONSE_FORMAT, API, EXECUTE_API }
    final Endpoint endpoint;
    final Stage stage;
    final int code;
    StickerDiagnostic(Endpoint endpoint, Stage stage, int code) {
        this.endpoint = endpoint; this.stage = stage;
        this.code = code > 0 && code <= 9999 ? code : 0;
    }
}

enum StickerError { AUTH, ACCESS, NETWORK, RATE_LIMITED, UNAVAILABLE, INVALID, UNCONFIRMED, METHOD_UNAVAILABLE }

final class StickerItem {
    final long id;
    final String imageUrl;
    StickerItem(long id, String imageUrl) { this.id = id; this.imageUrl = imageUrl; }
}

final class StickerPack {
    final long id;
    final String title;
    final String iconUrl;
    final List<StickerItem> stickers;
    StickerPack(long id, String title, List<StickerItem> stickers) {
        this(id, title, stickers, "");
    }
    StickerPack(long id, String title, List<StickerItem> stickers, String iconUrl) {
        this.id = id;
        this.title = title == null ? "" : title;
        this.iconUrl = iconUrl == null ? "" : iconUrl;
        this.stickers = Collections.unmodifiableList(new ArrayList<>(stickers));
    }
}
