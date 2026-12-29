package com.vktea.msg.info;

import com.vktea.msg.info.ChatInfoModels.Material;
import com.vktea.msg.info.ChatInfoModels.Page;

import java.util.Arrays;
import java.util.List;

/** Вложения переписки для проверок списков. */
final class MaterialFixtures {
    private MaterialFixtures() { }

    static Material photo(long id, String url) {
        return new Material(ChatInfoModels.PHOTO, id, 7, 100 + (int) id, 1000, 0, 0, 0, 0, "", "", url, "", "", "");
    }

    static Material video(long id, String title) {
        return new Material(ChatInfoModels.VIDEO, id, 7, 200, 1000, 0, 95, 1280, 720, title, "",
                "https://vk.com/video7_" + id, "", "", "");
    }

    static Material link(String title, String url) {
        return new Material(ChatInfoModels.LINK, 0, 0, 300, 1000, 0, 0, 0, 0, title, "", url, "", "", "");
    }

    static Material file(String title, String ext, long size) {
        return new Material(ChatInfoModels.FILE, 5, 7, 400, 1000, size, 0, 0, 0, title, "",
                "https://vk.com/doc7_5", "", "", ext);
    }

    static Material audio(String title, String artist) {
        return new Material(ChatInfoModels.AUDIO, 3, 7, 500, 1000, 0, 200, 0, 0, title, artist,
                "https://vk.com/mp3/x.mp3", "", "", "");
    }

    static List<Material> links(int count) {
        Material[] items = new Material[count];
        for (int index = 0; index < count; index++) items[index] = link("Link " + index, "https://site" + index + ".org");
        return Arrays.asList(items);
    }

    static <T> Page<T> page(List<T> items, boolean more) {
        return new Page<>(items, items.size(), more ? "42" : "", more);
    }
}
