package com.vktea.msg.info;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

import android.content.Context;
import android.widget.TextView;

import androidx.recyclerview.widget.RecyclerView;

import com.vktea.R;
import com.vktea.msg.info.ChatInfoModels.Material;

import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.annotation.Config;
import org.robolectric.annotation.LooperMode;

import java.util.ArrayList;
import java.util.List;

/** Строки материалов переписки: у каждого типа своя строка, тексты читаемы без сети. */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 28)
@LooperMode(LooperMode.Mode.PAUSED)
public class ChatMaterialAdapterTest {
    @Test public void everyTypeHasItsOwnRow() {
        assertEquals(ChatMaterialAdapter.PHOTO, ChatMaterialAdapter.kind(ChatInfoModels.PHOTO));
        assertEquals(ChatMaterialAdapter.VIDEO, ChatMaterialAdapter.kind(ChatInfoModels.VIDEO));
        assertEquals(ChatMaterialAdapter.LINK, ChatMaterialAdapter.kind(ChatInfoModels.LINK));
        assertEquals(ChatMaterialAdapter.FILE, ChatMaterialAdapter.kind(ChatInfoModels.FILE));
        assertEquals(ChatMaterialAdapter.AUDIO, ChatMaterialAdapter.kind(ChatInfoModels.AUDIO));
        assertEquals(ChatMaterialAdapter.PHOTO, ChatMaterialAdapter.kind("unknown"));
    }

    @Test public void linkRowNamesTheSiteWithoutScheme() {
        assertEquals("vk.com", ChatMaterialAdapter.host("https://vk.com/im?sel=42"));
        assertEquals("example.org", ChatMaterialAdapter.host("example.org/path"));
        assertEquals("example.org", ChatMaterialAdapter.host("https://example.org:8443/path"));
        assertEquals("", ChatMaterialAdapter.host(null));
        assertEquals("", ChatMaterialAdapter.host(""));
    }

    @Test public void sizesAreHumanReadable() {
        assertEquals("", ChatMaterialAdapter.size(0));
        assertEquals("512 Б", ChatMaterialAdapter.size(512));
        assertEquals("1.5 КБ", ChatMaterialAdapter.size(1536));
        assertEquals("2.0 МБ", ChatMaterialAdapter.size(2L * 1024 * 1024));
        assertEquals("1.0 ГБ", ChatMaterialAdapter.size(1024L * 1024 * 1024));
    }

    @Test public void linkRowFallsBackToTheAddressAndStartsWithTheFirstLetter() {
        Clicks clicks = new Clicks();
        ChatMaterialAdapter adapter = new ChatMaterialAdapter(ChatInfoModels.LINK, false, clicks);
        adapter.submit(MaterialFixtures.page(java.util.Arrays.asList(
                MaterialFixtures.link("Docs", "https://example.org/a"),
                MaterialFixtures.link("", "vk.com/b")), false));
        assertEquals(2, adapter.getItemCount());
        RecyclerView list = list();
        RecyclerView.ViewHolder first = adapter.createViewHolder(list, ChatMaterialAdapter.LINK);
        adapter.onBindViewHolder(first, 0);
        assertEquals("Docs", ((TextView) first.itemView.findViewById(R.id.chat_link_title)).getText().toString());
        assertEquals("example.org", ((TextView) first.itemView.findViewById(R.id.chat_link_url)).getText().toString());
        assertEquals("D", ((TextView) first.itemView.findViewById(R.id.chat_link_letter)).getText().toString());

        RecyclerView.ViewHolder second = adapter.createViewHolder(list, ChatMaterialAdapter.LINK);
        adapter.onBindViewHolder(second, 1);
        assertEquals("vk.com/b", ((TextView) second.itemView.findViewById(R.id.chat_link_title)).getText().toString());
        assertEquals("V", ((TextView) second.itemView.findViewById(R.id.chat_link_letter)).getText().toString());

        first.itemView.performClick();
        assertEquals(1, clicks.materials.size());
        assertEquals("https://example.org/a", clicks.materials.get(0).url);
    }

    @Test public void fileRowShowsExtensionAndSize() {
        ChatMaterialAdapter adapter = new ChatMaterialAdapter(ChatInfoModels.FILE, false, new Clicks());
        adapter.submit(MaterialFixtures.page(java.util.Arrays.asList(
                MaterialFixtures.file("Report", "pdf", 2048),
                MaterialFixtures.file("Untitled", "", 0)), false));
        RecyclerView list = list();
        RecyclerView.ViewHolder first = adapter.createViewHolder(list, ChatMaterialAdapter.FILE);
        adapter.onBindViewHolder(first, 0);
        Context context = first.itemView.getContext();
        assertEquals("Report", ((TextView) first.itemView.findViewById(R.id.document_title)).getText().toString());
        assertEquals(context.getString(R.string.chat_info_file_info, "pdf", "2.0 КБ"),
                ((TextView) first.itemView.findViewById(R.id.document_detail)).getText().toString());

        RecyclerView.ViewHolder second = adapter.createViewHolder(list, ChatMaterialAdapter.FILE);
        adapter.onBindViewHolder(second, 1);
        assertEquals(context.getString(R.string.documents_no_extension),
                ((TextView) second.itemView.findViewById(R.id.document_detail)).getText().toString());
    }

    @Test public void videoRowKeepsTheDurationAndPhotosCollectTheirAddresses() {
        Clicks clicks = new Clicks();
        ChatMaterialAdapter videos = new ChatMaterialAdapter(ChatInfoModels.VIDEO, false, clicks);
        videos.submit(MaterialFixtures.page(java.util.Collections.singletonList(MaterialFixtures.video(9, "Clip")), false));
        RecyclerView.ViewHolder video = videos.createViewHolder(list(), ChatMaterialAdapter.VIDEO);
        videos.onBindViewHolder(video, 0);
        assertEquals("Clip", ((TextView) video.itemView.findViewById(R.id.video_title)).getText().toString());
        assertEquals("1:35", ((TextView) video.itemView.findViewById(R.id.video_duration)).getText().toString());

        ChatMaterialAdapter photos = new ChatMaterialAdapter(ChatInfoModels.PHOTO, false, clicks);
        photos.submit(MaterialFixtures.page(java.util.Arrays.asList(
                MaterialFixtures.photo(1, "https://img/1.jpg"), MaterialFixtures.photo(2, "https://img/2.jpg")), false));
        assertEquals(java.util.Arrays.asList("https://img/1.jpg", "https://img/2.jpg"), photos.photoUrls());
        RecyclerView.ViewHolder photo = photos.createViewHolder(list(), ChatMaterialAdapter.PHOTO);
        photos.onBindViewHolder(photo, 1);
        photo.itemView.performClick();
        assertEquals(1, clicks.photos.size());
        assertEquals(Integer.valueOf(1), clicks.photos.get(0));
        photos.clear();
        assertEquals(0, photos.getItemCount());
        assertTrue(photos.isEmpty());
    }

    private static RecyclerView list() {
        // Тема приложения нужна для атрибутов вида selectableItemBackground в строках.
        android.content.Context context = new android.view.ContextThemeWrapper(
                RuntimeEnvironment.getApplication(), R.style.Theme_VKTea);
        RecyclerView list = new RecyclerView(context);
        list.setLayoutManager(new androidx.recyclerview.widget.LinearLayoutManager(context));
        return list;
    }

    private static final class Clicks implements ChatMaterialAdapter.Listener {
        final List<Integer> photos = new ArrayList<>();
        final List<Material> materials = new ArrayList<>();
        @Override public void onPhotoClicked(int position) { photos.add(position); }
        @Override public void onMaterialClicked(Material material) { materials.add(material); }
    }
}
