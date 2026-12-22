package com.vktea.msg;

import com.vktea.feed.ViewerPhoto;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/** URLs are retained exactly as provided; presentation must not rewrite CDN crop/signature parameters. */
public final class ChatAttachment {
    public final String type;
    public final String title;
    public final String subtitle;
    public final String previewUrl;
    public final String url;
    public final int width;
    public final int height;
    public final int duration;
    public final long id;
    public final long ownerId;
    public final String accessKey;
    public final String audioArtist;
    public final long stickerPackId;
    public final ViewerPhoto viewerPhoto;
    /** Photos nested in a shared wall post, in VK order. */
    public final List<ChatAttachment> wallPhotos;
    private final int[] waveform;

    public ChatAttachment(String type, String title, String subtitle, String previewUrl, String url,
                          int width, int height, int duration, long id, long ownerId, String accessKey) {
        this(type, title, subtitle, previewUrl, url, width, height, duration, id, ownerId, accessKey, null);
    }

    public ChatAttachment(String type, String title, String subtitle, String previewUrl, String url,
                          int width, int height, int duration, long id, long ownerId, String accessKey,
                          ViewerPhoto viewerPhoto) {
        this(type, title, subtitle, previewUrl, url, width, height, duration, id, ownerId, accessKey,
                viewerPhoto, null);
    }

    public ChatAttachment(String type, String title, String subtitle, String previewUrl, String url,
                          int width, int height, int duration, long id, long ownerId, String accessKey,
                          ViewerPhoto viewerPhoto, int[] waveform) {
        this(type, title, subtitle, previewUrl, url, width, height, duration, id, ownerId, accessKey,
                viewerPhoto, waveform, "");
    }

    public ChatAttachment(String type, String title, String subtitle, String previewUrl, String url,
                          int width, int height, int duration, long id, long ownerId, String accessKey,
                          ViewerPhoto viewerPhoto, int[] waveform, String audioArtist) {
        this(type, title, subtitle, previewUrl, url, width, height, duration, id, ownerId, accessKey,
                viewerPhoto, waveform, audioArtist, Collections.emptyList());
    }

    ChatAttachment(String type, String title, String subtitle, String previewUrl, String url,
                   int width, int height, int duration, long id, long ownerId, String accessKey,
                   ViewerPhoto viewerPhoto, int[] waveform, String audioArtist, List<ChatAttachment> wallPhotos) {
        this(type, title, subtitle, previewUrl, url, width, height, duration, id, ownerId, accessKey,
                viewerPhoto, waveform, audioArtist, wallPhotos, 0);
    }

    ChatAttachment(String type, String title, String subtitle, String previewUrl, String url,
                   int width, int height, int duration, long id, long ownerId, String accessKey,
                   ViewerPhoto viewerPhoto, int[] waveform, String audioArtist, List<ChatAttachment> wallPhotos,
                   long stickerPackId) {
        this.type = type == null || type.isEmpty() ? "unknown" : type;
        this.title = title == null || title.trim().isEmpty() ? "Вложение" : title;
        this.subtitle = subtitle == null ? "" : subtitle;
        this.previewUrl = previewUrl == null ? "" : previewUrl;
        this.url = url == null ? "" : url;
        this.width = Math.max(0, width);
        this.height = Math.max(0, height);
        this.duration = Math.max(0, duration);
        this.id = id;
        this.ownerId = ownerId;
        this.accessKey = accessKey == null ? "" : accessKey;
        this.audioArtist = audioArtist == null ? "" : audioArtist;
        this.stickerPackId = Math.max(0, stickerPackId);
        this.wallPhotos = Collections.unmodifiableList(new ArrayList<>(wallPhotos));
        this.waveform = waveform == null ? new int[0] : waveform.clone();
        this.viewerPhoto = viewerPhoto != null ? viewerPhoto
                : ("photo".equals(this.type) || "posted_photo".equals(this.type))
                ? new ViewerPhoto(this.url, id, ownerId, this.accessKey, 0, 0, 0, false, false, false, false) : null;
    }

    /** A snapshot of server-provided amplitude values; empty when unavailable. */
    public int[] waveform() { return waveform.clone(); }
}
