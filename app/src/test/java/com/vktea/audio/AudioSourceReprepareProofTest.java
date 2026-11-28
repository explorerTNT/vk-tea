package com.vktea.audio;

import static org.junit.Assert.*;
import static org.robolectric.Shadows.shadowOf;

import android.net.Uri;
import android.os.Handler;
import android.os.Looper;

import androidx.media3.common.C;
import androidx.media3.common.MediaItem;
import androidx.media3.common.PlaybackException;
import androidx.media3.common.Player;
import androidx.media3.common.util.UnstableApi;
import androidx.media3.datasource.DataSpec;
import androidx.media3.datasource.HttpDataSource;
import androidx.media3.datasource.TransferListener;
import androidx.media3.exoplayer.ExoPlayer;
import androidx.media3.exoplayer.drm.DrmSessionManagerProvider;
import androidx.media3.exoplayer.source.BaseMediaSource;
import androidx.media3.exoplayer.source.MediaPeriod;
import androidx.media3.exoplayer.source.MediaSource;
import androidx.media3.exoplayer.source.LoadEventInfo;
import androidx.media3.exoplayer.upstream.Allocator;
import androidx.media3.exoplayer.upstream.LoadErrorHandlingPolicy;

import com.vktea.audio.catalog.VkAudioPage;
import com.vktea.audio.catalog.VkAudioRepository;
import com.vktea.audio.catalog.VkAudioTrack;
import com.vktea.auth.Session;

import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.annotation.Config;
import org.robolectric.annotation.LooperMode;

import java.io.IOException;
import java.util.Collections;
import java.util.List;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

/** Checks the actual ExoPlayer/source lifecycle with synthetic sources and no I/O. */
@UnstableApi
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 28)
@LooperMode(LooperMode.Mode.PAUSED)
public class AudioSourceReprepareProofTest {
    @Test public void reprepareAfter404ResolvesVkIdentityAgain() throws Exception {
        FakeRepository repository = new FakeRepository();
        FakeFactory children = new FakeFactory();
        ExoPlayer player = new ExoPlayer.Builder(RuntimeEnvironment.getApplication())
                .setLooper(Looper.getMainLooper())
                .setMediaSourceFactory(new VkAudioMediaSourceFactory(children, repository, () -> true))
                .build();
        try {
            MediaItem item = new MediaItem.Builder().setMediaId("vk-audio:41_9").build();
            player.setMediaItem(item);
            player.prepare();
            await(() -> player.getPlayerError() != null);
            assertEquals(PlaybackException.ERROR_CODE_IO_BAD_HTTP_STATUS, player.getPlayerError().errorCode);
            assertEquals(1, repository.resolutions.get());
            assertEquals(Player.STATE_IDLE, player.getPlaybackState());
            player.prepare();
            await(() -> repository.resolutions.get() == 2 && children.created.get() == 2);
            assertEquals("vk-audio:41_9", player.getCurrentMediaItem().mediaId);
            assertEquals(2, children.created.get());
        } finally {
            player.release();
            repository.close();
        }
    }

    @Test public void attributedSource404AutomaticallyPreparesTheSameQueueOnce() throws Exception {
        FakeRepository repository = new FakeRepository();
        FakeFactory children = new FakeFactory();
        AudioSourceErrorTracker errors = new AudioSourceErrorTracker();
        CountingFactory sources = new CountingFactory(new VkAudioMediaSourceFactory(children, repository, () -> true,
                null, VkAudioIds::apiId, errors));
        ExoPlayer player = new ExoPlayer.Builder(RuntimeEnvironment.getApplication())
                .setLooper(Looper.getMainLooper())
                .setMediaSourceFactory(sources)
                .build();
        AudioHttpRecovery recovery = new AudioHttpRecovery(player, new Handler(Looper.getMainLooper()),
                errors, () -> true, Session::generation);
        try {
            MediaItem item = new MediaItem.Builder().setMediaId("vk-audio:41_9").build();
            player.setMediaItem(item);
            player.setPlayWhenReady(true);
            player.prepare();
            await(() -> repository.resolutions.get() == 2 && children.created.get() == 2);
            assertEquals(1, player.getMediaItemCount());
            assertEquals("vk-audio:41_9", player.getCurrentMediaItem().mediaId);
            assertEquals(0, player.getCurrentMediaItemIndex());
            assertEquals(0, player.getCurrentPosition());
            assertTrue(player.getPlayWhenReady());
            assertEquals("Media3 must reuse the armed ResolvedSource", 1, sources.created.get());
        } finally {
            recovery.close();
            player.release();
            repository.close();
        }
    }

    @Test public void repeatedAttributed404EndsAfterOneRecoveryInRealExoPlayer() throws Exception {
        FakeRepository repository = new FakeRepository();
        FakeFactory children = new FakeFactory(true);
        AudioSourceErrorTracker errors = new AudioSourceErrorTracker();
        ExoPlayer player = new ExoPlayer.Builder(RuntimeEnvironment.getApplication())
                .setLooper(Looper.getMainLooper())
                .setMediaSourceFactory(new VkAudioMediaSourceFactory(children, repository, () -> true,
                        null, VkAudioIds::apiId, errors))
                .build();
        AudioHttpRecovery recovery = new AudioHttpRecovery(player, new Handler(Looper.getMainLooper()),
                errors, () -> true, Session::generation);
        try {
            player.setMediaItem(new MediaItem.Builder().setMediaId("vk-audio:41_9").build());
            player.setPlayWhenReady(true);
            player.prepare();
            await(() -> repository.resolutions.get() == 2 && children.created.get() == 2
                    && player.getPlayerError() != null && player.getPlaybackState() == Player.STATE_IDLE);
            for (int i = 0; i < 20; i++) {
                shadowOf(Looper.getMainLooper()).idleFor(100, TimeUnit.MILLISECONDS);
                Thread.sleep(5);
            }
            assertEquals(2, repository.resolutions.get());
            assertEquals(2, children.created.get());
            assertNotNull(player.getPlayerError());
            assertEquals(Player.STATE_IDLE, player.getPlaybackState());
        } finally {
            recovery.close();
            player.release();
            repository.close();
        }
    }

    @Test public void tokenRefreshAfterPrepareWasQueuedCannotResolveUnderNewSession() throws Exception {
        android.content.Context context = RuntimeEnvironment.getApplication();
        Session.save(context, "synthetic-old-token", "41");
        FakeRepository repository = new FakeRepository();
        FakeFactory children = new FakeFactory();
        AudioSourceErrorTracker errors = new AudioSourceErrorTracker();
        CountingFactory sources = new CountingFactory(new VkAudioMediaSourceFactory(children, repository, () -> true,
                null, VkAudioIds::apiId, errors));
        ExoPlayer player = new ExoPlayer.Builder(context).setLooper(Looper.getMainLooper())
                .setMediaSourceFactory(sources).build();
        GateScheduler gate = new GateScheduler();
        AudioHttpRecovery recovery = new AudioHttpRecovery(player, gate::post, gate::cancel,
                errors, () -> true, Session::generation);
        try {
            player.setMediaItem(new MediaItem.Builder().setMediaId("vk-audio:41_9").build());
            player.setPlayWhenReady(true);
            player.prepare();
            await(() -> gate.pending != null && player.getPlayerError() != null);
            // The playback thread cannot capture credentials until this monitor is released.
            synchronized (Session.class) {
                gate.run(); // Arms the actual source and queues the asynchronous player.prepare().
                Session.save(context, "synthetic-new-token", "41");
            }
            await(() -> player.getPlayerError() != null && player.getPlaybackState() == Player.STATE_IDLE
                    && player.getPlayerError().errorCode != PlaybackException.ERROR_CODE_IO_BAD_HTTP_STATUS);
            assertEquals("Old recovery must not resolve in the new session", 1, repository.resolutions.get());
            assertEquals("The armed ResolvedSource must be the same instance", 1, sources.created.get());

            // A later, explicit user retry can prepare in the new session normally.
            player.prepare();
            await(() -> repository.resolutions.get() == 2 && children.created.get() == 2);
            assertEquals(1, sources.created.get());
        } finally {
            recovery.close();
            player.release();
            repository.close();
            context.getSharedPreferences("session", android.content.Context.MODE_PRIVATE).edit().clear().commit();
        }
    }

    private static void await(Check condition) throws Exception {
        long limit = System.nanoTime() + TimeUnit.SECONDS.toNanos(5);
        while (!condition.get() && System.nanoTime() < limit) {
            // ExoPlayer schedules source polling against elapsed time. PAUSED
            // Robolectric time must advance as well as letting its thread run.
            shadowOf(Looper.getMainLooper()).idleFor(100, TimeUnit.MILLISECONDS);
            Thread.sleep(5);
        }
        shadowOf(Looper.getMainLooper()).idle();
        assertTrue("Timed out waiting for synthetic player state", condition.get());
    }
    interface Check { boolean get(); }

    private static final class GateScheduler {
        Runnable pending;
        void post(Runnable task) { pending = task; }
        void cancel(Runnable task) { if (pending == task) pending = null; }
        void run() {
            Runnable task = pending;
            pending = null;
            assertNotNull(task);
            task.run();
        }
    }

    private static final class FakeRepository implements VkAudioRepository {
        final AtomicInteger resolutions = new AtomicInteger();
        @Override public Request getMyAudio(int offset, int count, Callback<VkAudioPage> callback) {
            throw new AssertionError();
        }
        @Override public Request getById(List<String> ids, Callback<List<VkAudioTrack>> callback) {
            int n = resolutions.incrementAndGet();
            callback.onSuccess(Collections.singletonList(new VkAudioTrack(9, 41, "", "", 60,
                    "https://synthetic.invalid/track" + n + ".mp3", "", true)));
            return new Request() {
                @Override public void cancel() { }
                @Override public boolean isCanceled() { return false; }
            };
        }
        @Override public void close() { }
    }

    private static final class FakeFactory implements MediaSource.Factory {
        final AtomicInteger created = new AtomicInteger();
        final boolean failAll;
        FakeFactory() { this(false); }
        FakeFactory(boolean failAll) { this.failAll = failAll; }
        @Override public MediaSource createMediaSource(MediaItem item) {
            int number = created.incrementAndGet();
            return new FakeSource(item, failAll || number == 1);
        }
        @Override public int[] getSupportedTypes() { return new int[]{C.CONTENT_TYPE_OTHER}; }
        @Override public MediaSource.Factory setDrmSessionManagerProvider(DrmSessionManagerProvider p) { return this; }
        @Override public MediaSource.Factory setLoadErrorHandlingPolicy(LoadErrorHandlingPolicy p) { return this; }
    }

    private static final class CountingFactory implements MediaSource.Factory {
        final MediaSource.Factory delegate;
        final AtomicInteger created = new AtomicInteger();
        CountingFactory(MediaSource.Factory delegate) { this.delegate = delegate; }
        @Override public MediaSource createMediaSource(MediaItem item) {
            created.incrementAndGet();
            return delegate.createMediaSource(item);
        }
        @Override public int[] getSupportedTypes() { return delegate.getSupportedTypes(); }
        @Override public MediaSource.Factory setDrmSessionManagerProvider(DrmSessionManagerProvider p) {
            delegate.setDrmSessionManagerProvider(p); return this;
        }
        @Override public MediaSource.Factory setLoadErrorHandlingPolicy(LoadErrorHandlingPolicy p) {
            delegate.setLoadErrorHandlingPolicy(p); return this;
        }
    }

    private static final class FakeSource extends BaseMediaSource {
        final MediaItem item;
        final boolean fail;
        final DataSpec data = new DataSpec(Uri.parse("https://synthetic.invalid/"));
        final HttpDataSource.InvalidResponseCodeException error = new HttpDataSource.InvalidResponseCodeException(
                404, "Synthetic", null, Collections.emptyMap(), data, new byte[0]);
        FakeSource(MediaItem item, boolean fail) { this.item = item; this.fail = fail; }
        @Override public MediaItem getMediaItem() { return item; }
        @Override protected void prepareSourceInternal(TransferListener listener) {
            if (fail) createEventDispatcher(null).loadError(
                    new LoadEventInfo(1, data, 0), C.DATA_TYPE_MEDIA, error, true);
        }
        @Override protected void releaseSourceInternal() { }
        @Override public void maybeThrowSourceInfoRefreshError() throws IOException {
            if (fail) throw error;
        }
        @Override public MediaPeriod createPeriod(MediaPeriodId id, Allocator allocator, long startPositionUs) {
            throw new AssertionError("Fixture never opens a period");
        }
        @Override public void releasePeriod(MediaPeriod period) { throw new AssertionError(); }
    }
}
