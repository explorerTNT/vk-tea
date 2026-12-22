package com.vktea.audio;

import static org.junit.Assert.*;
import android.content.Context;
import android.net.Uri;
import androidx.media3.common.MediaItem;
import androidx.media3.common.MediaMetadata;
import androidx.media3.common.Player;
import androidx.media3.common.util.UnstableApi;
import androidx.media3.exoplayer.ExoPlayer;
import com.vktea.audio.catalog.VkAudioRepository;
import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.annotation.Config;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.HashSet;
import java.util.Set;
import java.util.Collections;
import java.util.concurrent.atomic.AtomicInteger;

@UnstableApi
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 28)
public class AudioQueueStoreTest {
    Context context;
    ExoPlayer player;
    AudioQueueStore store;
    VkAudioRepository repository;
    @Before public void setup() {
        context = RuntimeEnvironment.getApplication();
        context.getSharedPreferences("audio_queue", Context.MODE_PRIVATE).edit().clear().commit();
        store = new AudioQueueStore(context);
        repository = VkAudioRepository.create(context);
        player = new ExoPlayer.Builder(context).setMediaSourceFactory(
                new VkAudioMediaSourceFactory(context, repository, () -> true)).build();
    }
    @After public void cleanup() { player.release(); repository.close(); store.clear(); }
    private MediaItem item(String id, boolean playable) {
        return new MediaItem.Builder().setMediaId(id).setUri("https://example.com/audio?secret=synthetic")
                .setMediaMetadata(new MediaMetadata.Builder().setTitle("Track").setArtist("Artist")
                        .setIsPlayable(playable).build()).build();
    }
    @Test public void restoresQueuePositionAndModesWithoutUrlsOrAutoplay() {
        player.setMediaItems(Arrays.asList(item("vk-audio:1_2", true), item("vk-audio:1_3", false)), 1, 1234);
        player.setShuffleModeEnabled(true); player.setRepeatMode(Player.REPEAT_MODE_ALL);
        store.save(player, "42");
        String raw = context.getSharedPreferences("audio_queue", Context.MODE_PRIVATE).getString("state", "");
        assertFalse(raw.contains("synthetic")); assertFalse(raw.contains("https"));
        player.clearMediaItems(); store.restore(player, "42");
        assertEquals(2, player.getMediaItemCount());
        assertEquals(1, player.getCurrentMediaItemIndex());
        assertEquals(1234, player.getCurrentPosition());
        assertFalse(player.getPlayWhenReady());
        assertTrue(player.getShuffleModeEnabled()); assertEquals(Player.REPEAT_MODE_ALL, player.getRepeatMode());
        assertEquals(Boolean.FALSE, player.getMediaItemAt(1).mediaMetadata.isPlayable);
        assertNull(player.getMediaItemAt(0).localConfiguration);
    }
    @Test public void rejectsOtherAccountsAndClearsStaleQueueForUnsupportedSource() {
        player.setMediaItem(item("vk-audio:1_2", true)); store.save(player, "42");
        player.clearMediaItems(); store.restore(player, "43"); assertEquals(0, player.getMediaItemCount());
        player.setMediaItem(MediaItem.fromUri("content://example/audio")); store.save(player, "42");
        player.clearMediaItems(); store.restore(player, "42"); assertEquals(0, player.getMediaItemCount());
    }

    @Test public void mixedQueuePersistsGrantedDocumentsAndSkipsUnsupportedWithoutSecrets() {
        Set<Uri> grants = new HashSet<>();
        Uri local = Uri.parse("content://documents.example/document/42");
        grants.add(local);
        store = new AudioQueueStore(context, () -> grants);
        MediaItem document = new MediaItem.Builder().setMediaId("https://private.invalid/?token=secret")
                .setUri(local).setMediaMetadata(new MediaMetadata.Builder()
                        .setTitle("https://private.invalid/?token=secret").setArtist("Artist").build()).build();
        MediaItem temporary = MediaItem.fromUri("content://documents.example/document/temp");
        MediaItem network = MediaItem.fromUri("https://private.invalid/audio?secret=synthetic");
        player.setMediaItems(Arrays.asList(item("vk-audio:1_2", true), document, temporary, network), 1, 1234);
        player.setRepeatMode(Player.REPEAT_MODE_ONE); player.setShuffleModeEnabled(true);
        AudioQueueStore.Result saved = store.save(player, "42");
        assertEquals(2, saved.excluded);
        String raw = context.getSharedPreferences("audio_queue", Context.MODE_PRIVATE).getString("state", "");
        assertFalse(raw.contains("https://")); assertFalse(raw.contains("secret"));
        assertFalse(raw.contains("/temp")); assertTrue(raw.contains("documents.example"));
        player.clearMediaItems(); player.setPlayWhenReady(true);
        AudioQueueStore.Result restored = store.restore(player, "42");
        assertEquals(2, restored.excluded); assertEquals(0, restored.unavailable);
        assertEquals(2, player.getMediaItemCount()); assertEquals(1, player.getCurrentMediaItemIndex());
        assertEquals(1234, player.getCurrentPosition()); assertFalse(player.getPlayWhenReady());
        assertEquals(local, player.getMediaItemAt(1).localConfiguration.uri);
        assertEquals(AudioUi.mediaId(local), player.getMediaItemAt(1).mediaId);
        assertEquals("", player.getMediaItemAt(1).mediaMetadata.title);
        assertEquals(Player.REPEAT_MODE_ONE, player.getRepeatMode()); assertTrue(player.getShuffleModeEnabled());
    }

    @Test public void revokedGrantSkipsSelectedDocumentAndResetsPosition() {
        Set<Uri> grants = new HashSet<>();
        Uri local = Uri.parse("content://documents.example/document/42"); grants.add(local);
        store = new AudioQueueStore(context, () -> grants);
        player.setMediaItems(Arrays.asList(item("vk-audio:1_2", true), MediaItem.fromUri(local),
                item("vk-audio:1_3", true)), 1, 9000);
        store.save(player, "42"); grants.clear(); player.clearMediaItems();
        AudioQueueStore.Result result = store.restore(player, "42");
        assertEquals(1, result.unavailable); assertEquals(2, player.getMediaItemCount());
        assertEquals("vk-audio:1_3", player.getCurrentMediaItem().mediaId);
        assertEquals(0, player.getCurrentPosition());
    }

    @Test public void selectedTemporarySourceFallsForwardWithoutReusingPosition() {
        store = new AudioQueueStore(context, Collections::emptySet);
        player.setMediaItems(Arrays.asList(item("vk-audio:1_2", true),
                MediaItem.fromUri("content://documents.example/temp"), item("vk-audio:1_3", true)), 1, 9000);
        assertEquals(1, store.save(player, "42").excluded);
        player.clearMediaItems(); store.restore(player, "42");
        assertEquals("vk-audio:1_3", player.getCurrentMediaItem().mediaId);
        assertEquals(0, player.getCurrentPosition());
    }

    @Test public void queryOrFragmentDocumentsAreNeverSavedEvenWithGrant() {
        store = new AudioQueueStore(context, () -> new HashSet<>(Arrays.asList(
                Uri.parse("content://documents.example/42?token=synthetic"),
                Uri.parse("content://documents.example/43#synthetic"))));
        player.setMediaItems(Arrays.asList(item("vk-audio:1_2", true),
                MediaItem.fromUri("content://documents.example/42?token=synthetic"),
                MediaItem.fromUri("content://documents.example/43#synthetic")));
        assertEquals(2, store.save(player, "42").excluded);
        String raw = context.getSharedPreferences("audio_queue", Context.MODE_PRIVATE).getString("state", "");
        assertFalse(raw.contains("synthetic"));
        player.clearMediaItems(); store.restore(player, "42"); assertEquals(1, player.getMediaItemCount());
    }

    @Test public void oldVersionStillRestoresVkQueue() {
        context.getSharedPreferences("audio_queue", Context.MODE_PRIVATE).edit().putString("state",
                "{\"version\":1,\"account\":\"42\",\"items\":[{\"id\":\"vk-audio:1_2\"}],\"index\":0,\"position\":1200}").commit();
        store.restore(player, "42"); assertEquals(1, player.getMediaItemCount());
        assertEquals(1200, player.getCurrentPosition()); assertFalse(player.getPlayWhenReady());
    }

    @Test public void persistedPermissionsAreSnapshottedOnceForEachOperation() {
        AtomicInteger calls = new AtomicInteger();
        Uri local = Uri.parse("content://documents.example/document/42");
        store = new AudioQueueStore(context, () -> { calls.incrementAndGet(); return Collections.singleton(local); });
        player.setMediaItems(Arrays.asList(MediaItem.fromUri(local), MediaItem.fromUri(local), item("vk-audio:1_2", true)));
        store.save(player, "42"); assertEquals(1, calls.get());
        player.clearMediaItems(); store.restore(player, "42"); assertEquals(2, calls.get());
        assertEquals(3, player.getMediaItemCount());
    }

    @Test public void failedSnapshotExplicitlyReportsFailureAndPreservesOldState() {
        player.setMediaItem(item("vk-audio:1_2", true)); store.save(player, "42");
        String old = context.getSharedPreferences("audio_queue", Context.MODE_PRIVATE).getString("state", null);
        store = new AudioQueueStore(context, () -> { throw new IllegalStateException("synthetic"); });
        player.setMediaItem(MediaItem.fromUri("content://documents.example/document/42"));
        assertTrue(store.save(player, "42").failed);
        assertEquals(old, context.getSharedPreferences("audio_queue", Context.MODE_PRIVATE).getString("state", null));
    }

    @Test public void failedPermissionLookupOnRestorePreservesSnapshot() {
        Uri local = Uri.parse("content://documents.example/document/42");
        store = new AudioQueueStore(context, () -> Collections.singleton(local));
        player.setMediaItems(Arrays.asList(item("vk-audio:1_2", true), MediaItem.fromUri(local)));
        store.save(player, "42");
        String old = context.getSharedPreferences("audio_queue", Context.MODE_PRIVATE).getString("state", null);
        player.clearMediaItems();
        store = new AudioQueueStore(context, () -> { throw new IllegalStateException("synthetic"); });
        assertTrue(store.restore(player, "42").failed);
        assertEquals(0, player.getMediaItemCount());
        assertEquals(old, context.getSharedPreferences("audio_queue", Context.MODE_PRIVATE).getString("state", null));
    }

    @Test public void corruptSnapshotIsClearedOnRestore() {
        context.getSharedPreferences("audio_queue", Context.MODE_PRIVATE).edit().putString("state", "not json").commit();
        assertTrue(store.restore(player, "42").failed);
        assertFalse(context.getSharedPreferences("audio_queue", Context.MODE_PRIVATE).contains("state"));
    }
    @Test public void onlyRecognizesAudioHeaders() {
        assertTrue(AudioOfflineCache.supportedAudio("ID3synthetic audio".getBytes(StandardCharsets.US_ASCII), 16));
        assertTrue(AudioOfflineCache.supportedAudio("OggSsynthetic data".getBytes(StandardCharsets.US_ASCII), 16));
        assertFalse(AudioOfflineCache.supportedAudio("#EXTM3U\n#EXTINF:".getBytes(StandardCharsets.US_ASCII), 16));
        assertFalse(AudioOfflineCache.supportedAudio("<html>not audio".getBytes(StandardCharsets.US_ASCII), 15));
    }
}
