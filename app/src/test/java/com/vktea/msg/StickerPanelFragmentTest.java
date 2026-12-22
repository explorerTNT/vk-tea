package com.vktea.msg;

import static org.junit.Assert.*;
import static org.robolectric.Shadows.shadowOf;

import android.os.Bundle;
import android.os.Looper;

import androidx.annotation.NonNull;
import androidx.appcompat.app.AppCompatActivity;
import androidx.lifecycle.ViewModel;
import androidx.lifecycle.ViewModelProvider;
import androidx.recyclerview.widget.RecyclerView;

import com.vktea.auth.Session;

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
import org.robolectric.util.ReflectionHelpers;

import java.util.Arrays;
import java.util.ArrayList;
import java.util.List;

@RunWith(RobolectricTestRunner.class)
@Config(sdk = 28)
@LooperMode(LooperMode.Mode.PAUSED)
public class StickerPanelFragmentTest {
    private ActivityController<AppCompatActivity> activity;
    private static FakeRepository repo;
    private static final StickerItem ITEM = new StickerItem(17, "");

    @Before public void setup() {
        Session.save(RuntimeEnvironment.getApplication(), "synthetic-token", "12", "synthetic-secret");
        repo = new FakeRepository();
        activity = Robolectric.buildActivity(AppCompatActivity.class).setup();
    }
    @After public void close() { if (activity != null) activity.close(); }

    @Test public void inFlightSendIsRetainedAcrossActualActivityRecreation() {
        TestPanel panel = new TestPanel();
        Bundle args = new Bundle(); args.putLong("peer", 42); panel.setArguments(args);
        panel.showNow(activity.get().getSupportFragmentManager(), "synthetic-panel");
        assertTrue(panel.getShowsDialog());
        assertNotNull(panel.getDialog());
        shadowOf(Looper.getMainLooper()).idle();
        assertEquals(1, repo.loads);
        repo.loadCallback.success(Arrays.asList(new StickerPack(1, "Synthetic", Arrays.asList(ITEM))));
        StickerPanelViewModel before = new ViewModelProvider(panel, panel.stickerModelFactory()).get(StickerPanelViewModel.class);
        before.send(ITEM);
        assertEquals(1, repo.sends);
        activity.recreate();
        shadowOf(Looper.getMainLooper()).idle();
        TestPanel restored = (TestPanel) activity.get().getSupportFragmentManager().findFragmentByTag("synthetic-panel");
        assertNotNull(restored);
        StickerPanelViewModel after = new ViewModelProvider(restored, restored.stickerModelFactory()).get(StickerPanelViewModel.class);
        assertSame(before, after);
        assertTrue(after.state().getValue().sending);
        assertEquals(1, repo.loads); assertEquals(1, repo.sends);
        repo.sendCallback.success(101L);
        assertFalse(after.state().getValue().sending);
        assertEquals(1, repo.sends);
    }

    @Test public void rapidShowCreatesOnlyOneDialog() {
        Session.clear(RuntimeEnvironment.getApplication());
        StickerPanelFragment.show(activity.get().getSupportFragmentManager(), 42);
        StickerPanelFragment.show(activity.get().getSupportFragmentManager(), 42);
        assertEquals(1, activity.get().getSupportFragmentManager().getFragments().size());
    }

    @SuppressWarnings({"rawtypes", "unchecked"})
    @Test public void styleBPanelShowsRealPacksAndSendingStillRequiresStickerTap() {
        android.content.SharedPreferences prefs = RuntimeEnvironment.getApplication()
                .getSharedPreferences("appearance", android.content.Context.MODE_PRIVATE);
        boolean old = prefs.getBoolean("style_b", false);
        prefs.edit().putBoolean("style_b", true).commit();
        try {
            TestPanel panel = new TestPanel();
            Bundle args = new Bundle(); args.putLong("peer", 42); panel.setArguments(args);
            panel.showNow(activity.get().getSupportFragmentManager(), "style-b-panel");
            repo.loadCallback.success(Arrays.asList(new StickerPack(1, "Synthetic", Arrays.asList(ITEM))));
            assertEquals(android.view.Gravity.BOTTOM, panel.getDialog().getWindow().getAttributes().gravity);
            assertEquals(0, repo.sends);
            RecyclerView strip = ReflectionHelpers.getField(panel, "packs");
            RecyclerView.Adapter packs = strip.getAdapter();
            RecyclerView.ViewHolder pack = packs.onCreateViewHolder(strip, 0);
            packs.onBindViewHolder(pack, 0);
            assertTrue(pack.itemView.isSelected());
            RecyclerView.Adapter stickers = ReflectionHelpers.getField(panel, "adapter");
            RecyclerView grid = new RecyclerView(activity.get());
            RecyclerView.ViewHolder sticker = stickers.onCreateViewHolder(grid, 0);
            stickers.onBindViewHolder(sticker, 0);
            assertEquals(android.graphics.Color.TRANSPARENT,
                    ((android.graphics.drawable.ColorDrawable) sticker.itemView.getBackground()).getColor());
            sticker.itemView.performClick();
            assertEquals(1, repo.sends);
        } finally {
            prefs.edit().putBoolean("style_b", old).commit();
        }
    }

    @Test public void messageStickerOpensItsPackWithoutSendingAndCanFindPackByStickerId() {
        TestPanel panel = new TestPanel();
        Bundle args = new Bundle(); args.putLong("peer", 42); args.putLong("target_pack", 2); args.putLong("target_sticker", 17);
        panel.setArguments(args); panel.showNow(activity.get().getSupportFragmentManager(), "target-panel");
        StickerItem other = new StickerItem(99, "");
        List<StickerPack> catalogue = Arrays.asList(new StickerPack(1, "First", Arrays.asList(other)),
                new StickerPack(2, "Target", Arrays.asList(ITEM)));
        repo.loadCallback.success(catalogue);
        assertEquals(1, (int) ReflectionHelpers.getField(panel, "selected"));
        assertEquals(0, repo.sends);
        assertEquals(1, StickerPanelFragment.matchingPack(catalogue, 0, 17));
        assertEquals(-1, StickerPanelFragment.matchingPack(catalogue, 123, 17));
    }

    @Test public void missingMessagePackDoesNotSelectAnUnrelatedPack() {
        TestPanel panel = new TestPanel();
        Bundle args = new Bundle(); args.putLong("peer", 42); args.putLong("target_pack", 123);
        panel.setArguments(args); panel.showNow(activity.get().getSupportFragmentManager(), "missing-panel");
        repo.loadCallback.success(Arrays.asList(new StickerPack(1, "Other", Arrays.asList(ITEM))));
        assertEquals(-1, (int) ReflectionHelpers.getField(panel, "selected"));
        android.widget.TextView status = ReflectionHelpers.getField(panel, "status");
        assertEquals(activity.get().getString(com.vktea.R.string.stickers_pack_unavailable), status.getText().toString());
        assertEquals(0, repo.sends);
    }

    @SuppressWarnings({"rawtypes", "unchecked"})
    @Test public void largeCatalogueUsesRecycledPackStripAndRetainsTargetAndSendState() {
        TestPanel panel = new TestPanel();
        Bundle args = new Bundle(); args.putLong("peer", 42); args.putLong("target_pack", 500);
        panel.setArguments(args); panel.showNow(activity.get().getSupportFragmentManager(), "large-panel");
        List<StickerPack> catalogue = new ArrayList<>();
        for (int i = 1; i <= 500; i++) catalogue.add(new StickerPack(i, "Pack " + i, Arrays.asList(ITEM)));
        repo.loadCallback.success(catalogue);

        RecyclerView strip = ReflectionHelpers.getField(panel, "packs");
        RecyclerView.Adapter adapter = strip.getAdapter();
        assertNotNull(adapter);
        assertEquals(500, adapter.getItemCount());
        assertEquals(499, (int) ReflectionHelpers.getField(panel, "selected"));
        RecyclerView.ViewHolder holder = adapter.onCreateViewHolder(strip, 0);
        adapter.onBindViewHolder(holder, 499);
        android.widget.ImageButton last = (android.widget.ImageButton) holder.itemView;
        assertEquals("Pack 500", last.getContentDescription().toString());
        assertNotNull("A pack without an icon shows the neutral placeholder", last.getDrawable());
        assertEquals(1f, last.getAlpha(), .001f);
        assertTrue(last.isEnabled());
        assertEquals(0, repo.sends);

        StickerPanelViewModel model = new ViewModelProvider(panel, panel.stickerModelFactory()).get(StickerPanelViewModel.class);
        model.send(ITEM);
        assertEquals(1, repo.sends);
        assertSame(adapter, strip.getAdapter());
        adapter.onBindViewHolder(holder, 499);
        assertFalse(last.isEnabled());
        assertEquals(499, (int) ReflectionHelpers.getField(panel, "selected"));
    }

    @SuppressWarnings({"rawtypes", "unchecked"})
    @Test public void packIconsRetainAccessibleTitleAndRejectRecycledOrOldSessionImages() {
        TestPanel panel = new TestPanel();
        Bundle args = new Bundle(); args.putLong("peer", 42); panel.setArguments(args);
        panel.showNow(activity.get().getSupportFragmentManager(), "pack-icons");
        repo.loadCallback.success(Arrays.asList(new StickerPack(1, "Synthetic pack", Arrays.asList(ITEM))));
        RecyclerView strip = ReflectionHelpers.getField(panel, "packs");
        RecyclerView.Adapter adapter = strip.getAdapter();
        RecyclerView.ViewHolder holder = adapter.onCreateViewHolder(strip, 0);
        adapter.onBindViewHolder(holder, 0);
        android.widget.ImageButton image = (android.widget.ImageButton) holder.itemView;
        assertEquals("Synthetic pack", image.getContentDescription().toString());
        assertNotNull(image.getDrawable());
        Object binding = image.getTag(com.vktea.R.id.sticker_pack_icon_binding);
        android.graphics.drawable.ColorDrawable candidate = new android.graphics.drawable.ColorDrawable(0xffcc88ff);
        assertTrue(StickerPanelFragment.applyPackIconIfCurrent(image, binding, candidate));
        adapter.onViewRecycled(holder);
        assertFalse(StickerPanelFragment.applyPackIconIfCurrent(image, binding, candidate));
        adapter.onBindViewHolder(holder, 0);
        Object oldSession = image.getTag(com.vktea.R.id.sticker_pack_icon_binding);
        Session.save(RuntimeEnvironment.getApplication(), "other-synthetic-token", "13");
        assertFalse(StickerPanelFragment.applyPackIconIfCurrent(image, oldSession, candidate));
    }

    public static class TestPanel extends StickerPanelFragment {
        @NonNull @Override ViewModelProvider.Factory stickerModelFactory() {
            return new ViewModelProvider.Factory() {
                @NonNull @Override public <T extends ViewModel> T create(@NonNull Class<T> type) {
                    return type.cast(new StickerPanelViewModel(RuntimeEnvironment.getApplication(), repo));
                }
            };
        }
    }
    private static final class FakeRepository implements StickerRepository {
        int loads, sends;
        Callback<List<StickerPack>> loadCallback;
        Callback<Long> sendCallback;
        @Override public Request load(Callback<List<StickerPack>> callback) { loads++; loadCallback = callback; return () -> { }; }
        @Override public Request send(long peerId, long stickerId, int randomId, Callback<Long> callback) { sends++; sendCallback = callback; return () -> { }; }
        @Override public void close() { }
    }
}
