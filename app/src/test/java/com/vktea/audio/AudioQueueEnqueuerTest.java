package com.vktea.audio;

import static org.junit.Assert.*;

import android.content.Context;

import androidx.media3.common.ForwardingPlayer;
import androidx.media3.common.MediaItem;
import androidx.media3.common.Player;
import androidx.media3.common.util.UnstableApi;
import androidx.media3.exoplayer.ExoPlayer;

import com.vktea.audio.catalog.VkAudioTrack;
import com.vktea.audio.catalog.VkAudioPage;
import com.vktea.audio.catalog.VkAudioRepository;
import com.vktea.auth.Session;

import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.annotation.Config;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

@UnstableApi
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 28)
public class AudioQueueEnqueuerTest {
    private Context context;
    private ExoPlayer timeline;
    private GuardedPlayer player;
    private long generation;

    @Before public void setup() {
        context = RuntimeEnvironment.getApplication();
        context.getSharedPreferences("session", Context.MODE_PRIVATE).edit().clear().commit();
        Session.save(context, "synthetic-token", "41");
        generation = Session.generation();
        timeline = new ExoPlayer.Builder(context)
                .setMediaSourceFactory(new VkAudioMediaSourceFactory(context, new NeverNetworkRepository(), () -> true))
                .build();
        player = new GuardedPlayer(timeline);
    }
    @After public void cleanup() {
        timeline.release();
        AudioSources.clearPrivateAccess();
        context.getSharedPreferences("session", Context.MODE_PRIVATE).edit().clear().commit();
    }

    @Test public void appendPreservesCurrentPositionAndDoesNotStartPausedPlayer() {
        timeline.setMediaItems(Arrays.asList(item(1), item(2)), 1, 27_000);
        timeline.setRepeatMode(Player.REPEAT_MODE_ONE);
        timeline.setShuffleModeEnabled(true);
        AudioQueueEnqueuer.Result result = AudioQueueEnqueuer.request(context, player, track(3, true), generation);
        assertEquals(AudioQueueEnqueuer.Result.REQUESTED, result);
        assertEquals(3, timeline.getMediaItemCount());
        assertEquals("vk-audio:41_3", timeline.getMediaItemAt(2).mediaId);
        assertNull(timeline.getMediaItemAt(2).localConfiguration);
        assertEquals(1, timeline.getCurrentMediaItemIndex());
        assertEquals(27_000, timeline.getCurrentPosition());
        assertFalse(timeline.getPlayWhenReady());
        assertEquals(Player.REPEAT_MODE_ONE, timeline.getRepeatMode());
        assertTrue(timeline.getShuffleModeEnabled());
        assertEquals(0, player.prepares);
        assertEquals(0, player.plays);
    }

    @Test public void playingQueueKeepsPlaybackIntentAndDuplicateIsNotAdded() {
        timeline.setMediaItem(item(1));
        timeline.setPlayWhenReady(true);
        assertEquals(AudioQueueEnqueuer.Result.DUPLICATE,
                AudioQueueEnqueuer.request(context, player, track(1, true), generation));
        assertEquals(AudioQueueEnqueuer.Result.REQUESTED,
                AudioQueueEnqueuer.request(context, player, track(2, true), generation));
        assertEquals(2, timeline.getMediaItemCount());
        assertTrue(timeline.getPlayWhenReady());
        assertEquals(0, player.plays);
    }

    @Test public void endedQueueWithPlayIntentIsPausedBeforeAppend() {
        timeline.setMediaItem(item(1));
        timeline.setPlayWhenReady(true);
        player.ended = true;
        assertEquals(AudioQueueEnqueuer.Result.REQUESTED_PAUSED,
                AudioQueueEnqueuer.request(context, player, track(2, true), generation));
        assertFalse(timeline.getPlayWhenReady());
        assertEquals(2, timeline.getMediaItemCount());
        assertEquals(0, player.prepares);
        assertEquals(0, player.plays);
    }

    @Test public void emptyPlayWhenReadyIsPausedBeforeAppending() {
        timeline.setPlayWhenReady(true);
        assertEquals(AudioQueueEnqueuer.Result.REQUESTED_PAUSED,
                AudioQueueEnqueuer.request(context, player, track(2, true), generation));
        assertFalse(timeline.getPlayWhenReady());
        assertEquals(1, timeline.getMediaItemCount());
        assertEquals(0, player.prepares);
        assertEquals(0, player.plays);
    }

    @Test public void rejectsStaleSessionUnavailableAndMissingCommands() {
        assertEquals(AudioQueueEnqueuer.Result.UNAVAILABLE,
                AudioQueueEnqueuer.request(context, player, track(1, false), generation));
        assertEquals(AudioQueueEnqueuer.Result.NO_PLAYER,
                AudioQueueEnqueuer.request(context, null, track(1, true), generation));
        player.allowChange = false;
        assertEquals(AudioQueueEnqueuer.Result.NO_PLAYER,
                AudioQueueEnqueuer.request(context, player, track(1, true), generation));
        Session.save(context, "other-synthetic-token", "42");
        assertEquals(AudioQueueEnqueuer.Result.SESSION_CHANGED,
                AudioQueueEnqueuer.request(context, player, track(1, true), generation));
        assertEquals(0, timeline.getMediaItemCount());
    }

    @Test public void boundsPersistedQueueAndReportsMixedQueue() {
        List<MediaItem> full = new ArrayList<>();
        for (int i = 1; i <= AudioQueueStore.MAX_ITEMS; i++) full.add(item(i));
        timeline.setMediaItems(full);
        assertEquals(AudioQueueEnqueuer.Result.FULL,
                AudioQueueEnqueuer.request(context, player, track(2001, true), generation));
        assertEquals(AudioQueueStore.MAX_ITEMS, timeline.getMediaItemCount());
        timeline.setMediaItem(new MediaItem.Builder().setMediaId("local").setUri("content://synthetic/audio").build());
        assertEquals(AudioQueueEnqueuer.Result.REQUESTED_TEMPORARY,
                AudioQueueEnqueuer.request(context, player, track(2001, true), generation));
    }

    @Test public void unresolvedCommandBlocksDoubleTapUntilTimelineShowsItem() {
        timeline.setMediaItem(item(1));
        player.deferAdd = true;
        assertEquals(AudioQueueEnqueuer.Result.REQUESTED,
                AudioQueueEnqueuer.request(context, player, track(2, true), generation));
        assertEquals(AudioQueueEnqueuer.Result.PENDING,
                AudioQueueEnqueuer.request(context, player, track(2, true), generation));
        assertEquals(AudioQueueEnqueuer.Result.PENDING,
                AudioQueueEnqueuer.request(context, player, track(3, true), generation));
        assertEquals(1, timeline.getMediaItemCount());
        player.deliver();
        assertEquals(AudioQueueEnqueuer.Result.DUPLICATE,
                AudioQueueEnqueuer.request(context, player, track(2, true), generation));
        assertEquals(AudioQueueEnqueuer.Result.REQUESTED,
                AudioQueueEnqueuer.request(context, player, track(3, true), generation));
    }

    @Test public void unresolvedCommandCannotOverflowQueueAtStorageBoundary() {
        List<MediaItem> nearlyFull = new ArrayList<>();
        for (int i = 1; i < AudioQueueStore.MAX_ITEMS; i++) nearlyFull.add(item(i));
        timeline.setMediaItems(nearlyFull);
        player.deferAdd = true;
        assertEquals(AudioQueueEnqueuer.Result.REQUESTED,
                AudioQueueEnqueuer.request(context, player, track(2000, true), generation));
        assertEquals(AudioQueueEnqueuer.Result.PENDING,
                AudioQueueEnqueuer.request(context, player, track(2001, true), generation));
        player.deliver();
        assertEquals(AudioQueueEnqueuer.Result.FULL,
                AudioQueueEnqueuer.request(context, player, track(2001, true), generation));
        assertEquals(AudioQueueStore.MAX_ITEMS, timeline.getMediaItemCount());
    }

    private static MediaItem item(int id) {
        return new MediaItem.Builder().setMediaId("vk-audio:41_" + id).build();
    }
    private static VkAudioTrack track(int id, boolean available) {
        return new VkAudioTrack(id, 41, "Synthetic", "Track", 60,
                "https://synthetic.invalid/audio", "private-key", available);
    }
    private static final class GuardedPlayer extends ForwardingPlayer {
        boolean allowChange = true, ended, deferAdd;
        MediaItem pending;
        int prepares, plays;
        GuardedPlayer(Player wrapped) { super(wrapped); }
        @Override public boolean isCommandAvailable(int command) {
            return command != Player.COMMAND_CHANGE_MEDIA_ITEMS || allowChange;
        }
        @Override public int getPlaybackState() { return ended ? Player.STATE_ENDED : super.getPlaybackState(); }
        @Override public void addMediaItem(MediaItem item) {
            if (deferAdd) pending = item;
            else super.addMediaItem(item);
        }
        void deliver() {
            MediaItem item = pending;
            pending = null;
            super.addMediaItem(item);
        }
        @Override public void prepare() { prepares++; super.prepare(); }
        @Override public void play() { plays++; super.play(); }
    }
    private static final class NeverNetworkRepository implements VkAudioRepository {
        @Override public Request getMyAudio(int offset, int count, Callback<VkAudioPage> callback) {
            throw new AssertionError("Adding to a paused queue must not load a catalog");
        }
        @Override public Request getById(List<String> ids, Callback<List<VkAudioTrack>> callback) {
            throw new AssertionError("Adding to a paused queue must not resolve a source");
        }
        @Override public void close() { }
    }
}
