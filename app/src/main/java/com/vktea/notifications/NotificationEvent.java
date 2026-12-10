package com.vktea.notifications;

/** Displayable event. An empty URL means there is no known safe target. */
public final class NotificationEvent {
    public final String type, actorName, actorPhoto, text, parentText, url;
    /** Access key from the legacy photo/video parent; never inferred from an arbitrary URL. */
    public final String accessKey;
    public final long date, commentId;
    public NotificationEvent(String type, long date, String actorName, String actorPhoto, String text, String parentText, String url) {
        this(type, date, actorName, actorPhoto, text, parentText, url, "");
    }
    public NotificationEvent(String type, long date, String actorName, String actorPhoto, String text,
                             String parentText, String url, String accessKey) {
        this(type, date, actorName, actorPhoto, text, parentText, url, accessKey, 0);
    }
    public NotificationEvent(String type, long date, String actorName, String actorPhoto, String text,
                             String parentText, String url, String accessKey, long commentId) {
        this.commentId = Math.max(0, commentId);
        this.type = type; this.date = date; this.actorName = actorName; this.actorPhoto = actorPhoto;
        this.text = text; this.parentText = parentText; this.url = url;
        this.accessKey = accessKey == null ? "" : accessKey;
    }
}
