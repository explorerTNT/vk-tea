package com.vktea.fave;

import java.io.UnsupportedEncodingException;
import java.net.URLEncoder;

/** Maps supported VK bookmark types to explicit, typed removal requests. */
final class FaveRemoval {
    final String method;
    final String params;

    private FaveRemoval(String method, String params) {
        this.method = method;
        this.params = params;
    }

    static FaveRemoval forEntry(FaveModels.FaveEntry entry) {
        if (entry == null) return null;
        switch (entry.kind) {
            case POST:
                return object("fave.removePost", "id", entry);
            case VIDEO:
                return object("fave.removeVideo", "id", entry);
            case ARTICLE:
                return object("fave.removeArticle", "article_id", entry);
            case USER:
                return entry.ownerId > 0 ? new FaveRemoval("fave.removePage", "user_id=" + entry.ownerId) : null;
            case GROUP:
                return entry.ownerId < 0 && entry.ownerId != Long.MIN_VALUE
                        ? new FaveRemoval("fave.removePage", "group_id=" + (-entry.ownerId)) : null;
            case LINK:
                if (entry.openUrl.isEmpty()) return null;
                try {
                    return new FaveRemoval("fave.removeLink", "link=" + URLEncoder.encode(entry.openUrl, "UTF-8"));
                } catch (UnsupportedEncodingException e) {
                    throw new AssertionError(e); // UTF-8 is required on Android.
                }
            default:
                // In particular, the modern fave API does not define removal for photos.
                return null;
        }
    }

    private static FaveRemoval object(String method, String idParam, FaveModels.FaveEntry entry) {
        if (entry.ownerId == 0 || entry.itemId <= 0) return null;
        // Signed query parameters follow alphabetical order.
        return new FaveRemoval(method, idParam + "=" + entry.itemId + "&owner_id=" + entry.ownerId);
    }
}
