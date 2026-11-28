package com.vktea.audio.catalog;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/** One server page; totalCount is -1 when VK omitted a usable total. */
public final class VkAudioPlaylistPage {
    public final int totalCount;
    public final int consumedCount;
    public final List<VkAudioPlaylist> items;

    public VkAudioPlaylistPage(int totalCount, int consumedCount, List<VkAudioPlaylist> items) {
        this.totalCount = Math.max(-1, totalCount);
        this.consumedCount = Math.max(0, consumedCount);
        this.items = Collections.unmodifiableList(new ArrayList<>(items));
    }
}
