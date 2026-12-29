package com.vktea.msg.info;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;
import static org.robolectric.Shadows.shadowOf;

import android.content.Intent;
import android.os.Bundle;
import android.view.View;
import android.widget.FrameLayout;
import android.widget.TextView;

import androidx.fragment.app.FragmentActivity;
import androidx.recyclerview.widget.GridLayoutManager;
import androidx.recyclerview.widget.RecyclerView;

import com.vktea.R;
import com.vktea.auth.Session;
import com.vktea.feed.PhotoViewerActivity;
import com.vktea.msg.info.ChatInfoModels.Material;
import com.vktea.msg.info.ChatInfoModels.Page;

import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.Robolectric;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.android.controller.ActivityController;
import org.robolectric.annotation.Config;
import org.robolectric.annotation.LooperMode;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;

/** Вкладки с материалами переписки: страница читается, когда вкладка видима, короткая страница догоняет остальное. */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 28)
@LooperMode(LooperMode.Mode.PAUSED)
public class ChatMaterialsFragmentTest {
    private static final long PEER = ChatInfoFixtures.PEER;
    private ActivityController<Host> controller;
    private Host host;
    private FakeChatInfoRepository repository;

    @Before public void open() {
        Session.save(RuntimeEnvironment.getApplication(), "synthetic-materials-token", "42");
        controller = Robolectric.buildActivity(Host.class).setup();
        host = controller.get();
        repository = host.repository;
    }

    @After public void close() {
        if (controller != null) controller.close();
        Session.clear(RuntimeEnvironment.getApplication());
    }

    /** Экран высотой 600dp: строк ссылок видно несколько, сетка фото влезает целиком при любой плотности. */
    private RecyclerView list() {
        RecyclerView list = host.fragment.requireView().findViewById(R.id.chat_materials_list);
        int height = Math.round(600 * list.getResources().getDisplayMetrics().density);
        list.measure(View.MeasureSpec.makeMeasureSpec(1080, View.MeasureSpec.EXACTLY),
                View.MeasureSpec.makeMeasureSpec(height, View.MeasureSpec.EXACTLY));
        list.layout(0, 0, 1080, height);
        return list;
    }

    private TextView state() { return host.fragment.requireView().findViewById(R.id.chat_materials_state); }

    private View progress() { return host.fragment.requireView().findViewById(R.id.chat_materials_progress); }

    @Test public void theVisibleTabAsksForItsOwnTypeOnceVisible() {
        assertEquals("materials link ", repository.last());
        assertEquals(View.VISIBLE, progress().getVisibility());
        assertEquals(View.GONE, state().getVisibility());

        repository.materials.success(MaterialFixtures.page(MaterialFixtures.links(2), false));
        shadowOf(android.os.Looper.getMainLooper()).idle();
        RecyclerView list = list();
        assertEquals(2, list.getAdapter().getItemCount());
        assertEquals(2, list.getChildCount());
        View first = list.getChildAt(0);
        assertEquals("Link 0", ((TextView) first.findViewById(R.id.chat_link_title)).getText().toString());
        assertEquals("site0.org", ((TextView) first.findViewById(R.id.chat_link_url)).getText().toString());
        assertEquals(View.GONE, progress().getVisibility());
        assertEquals(View.GONE, state().getVisibility());
        first.performClick();
        assertEquals(Collections.singletonList("https://site0.org"), urls(host.fragment.opened));
    }

    @Test public void photosAreAGridAndOpenTheGalleryWithEveryShownPhoto() {
        host.show(ChatInfoModels.PHOTO);
        assertEquals("materials photo ", repository.last());
        List<Material> photos = Arrays.asList(MaterialFixtures.photo(1, "https://img/1.jpg"),
                MaterialFixtures.photo(2, "https://img/2.jpg"), MaterialFixtures.photo(3, "https://img/3.jpg"));
        repository.materials.success(MaterialFixtures.page(photos, false));
        shadowOf(android.os.Looper.getMainLooper()).idle();
        RecyclerView list = list();
        assertEquals(3, ((GridLayoutManager) list.getLayoutManager()).getSpanCount());
        assertEquals(3, list.getChildCount());
        list.getChildAt(2).performClick();
        Intent opened = shadowOf(host).getNextStartedActivity();
        assertEquals(PhotoViewerActivity.class.getName(), opened.getComponent().getClassName());
        assertEquals(Arrays.asList("https://img/1.jpg", "https://img/2.jpg", "https://img/3.jpg"),
                opened.getStringArrayListExtra(PhotoViewerActivity.EXTRA_PHOTOS));
        assertEquals(2, opened.getIntExtra(PhotoViewerActivity.EXTRA_INDEX, -1));
    }

    @Test public void anEmptyPageSaysThereIsNothing() {
        repository.materials.success(Page.<Material>empty());
        shadowOf(android.os.Looper.getMainLooper()).idle();
        assertEquals(View.VISIBLE, state().getVisibility());
        assertEquals(host.getString(R.string.chat_info_materials_empty), state().getText().toString());
        assertEquals(View.GONE, host.fragment.requireView().findViewById(R.id.chat_materials_retry).getVisibility());
    }

    @Test public void aRefusalShowsItsCodeAndRetryReadsTheFirstPageAgain() {
        repository.materials.error(ChatInfoFixtures.api(15));
        shadowOf(android.os.Looper.getMainLooper()).idle();
        assertEquals(View.VISIBLE, state().getVisibility());
        assertTrue(state().getText().toString().contains("15"));
        View retry = host.fragment.requireView().findViewById(R.id.chat_materials_retry);
        assertEquals(View.VISIBLE, retry.getVisibility());
        retry.performClick();
        assertEquals(2, repository.count("materials link"));
        assertEquals("materials link ", repository.last());
        assertEquals(View.VISIBLE, progress().getVisibility());
        repository.materials.success(MaterialFixtures.page(MaterialFixtures.links(1), false));
        shadowOf(android.os.Looper.getMainLooper()).idle();
        assertEquals(1, list().getAdapter().getItemCount());
        assertEquals(View.GONE, state().getVisibility());
    }

    @Test public void aShortPageAsksForTheRestByItselfAndStopsAtTheEnd() {
        repository.materials.success(MaterialFixtures.page(MaterialFixtures.links(2), true));
        shadowOf(android.os.Looper.getMainLooper()).idle();
        assertEquals(2, repository.count("materials link"));
        assertEquals("materials link 42", repository.last());
        repository.materials.success(MaterialFixtures.page(MaterialFixtures.links(3), false));
        shadowOf(android.os.Looper.getMainLooper()).idle();
        assertEquals(2, repository.count("materials link"));
        assertEquals(5, list().getAdapter().getItemCount());
    }

    @Test public void aFullPageWaitsForTheScroll() {
        repository.materials.success(MaterialFixtures.page(MaterialFixtures.links(30), true));
        shadowOf(android.os.Looper.getMainLooper()).idle();
        list();
        shadowOf(android.os.Looper.getMainLooper()).idle();
        assertEquals(1, repository.count("materials link"));
    }

    @Test public void theRepositoryOfTheScreenIsNotClosedByATab() {
        controller.close();
        controller = null;
        assertFalse(repository.closed);
    }

    private static List<String> urls(List<Material> materials) {
        List<String> urls = new ArrayList<>();
        for (Material material : materials) urls.add(material.url);
        return urls;
    }

    public static class RecordingFragment extends ChatMaterialsFragment {
        final List<Material> opened = new ArrayList<>();
        @Override protected void open(Material material) { opened.add(material); }
    }

    public static class Host extends FragmentActivity implements ChatMaterialsFragment.Source {
        final FakeChatInfoRepository repository = new FakeChatInfoRepository();
        RecordingFragment fragment;

        @Override protected void onCreate(Bundle state) {
            super.onCreate(state);
            FrameLayout content = new FrameLayout(this);
            content.setId(R.id.content);
            setContentView(content);
            show(ChatInfoModels.LINK);
        }

        void show(String type) {
            RecordingFragment next = new RecordingFragment();
            Bundle args = new Bundle();
            args.putLong("peer_id", PEER);
            args.putString("type", type);
            next.setArguments(args);
            fragment = next;
            getSupportFragmentManager().beginTransaction().replace(R.id.content, next).commitNow();
        }

        @Override public ChatInfoRepository materialsRepository() { return repository; }
    }
}
