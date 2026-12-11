package com.vktea.audio;

import static org.junit.Assert.*;
import static org.robolectric.Shadows.shadowOf;

import android.content.Context;
import android.os.Bundle;
import android.os.Looper;
import android.widget.TextView;

import androidx.appcompat.app.AlertDialog;
import androidx.appcompat.app.AppCompatActivity;
import androidx.media3.common.MediaItem;
import androidx.media3.exoplayer.ExoPlayer;

import com.vktea.R;
import com.vktea.auth.Session;
import com.vktea.audio.catalog.VkAudioError;
import com.vktea.audio.catalog.VkAudioPage;
import com.vktea.audio.catalog.VkAudioRepository;
import com.vktea.audio.catalog.VkAudioTrack;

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
import org.robolectric.shadows.ShadowDialog;

import java.util.Collections;
import java.util.List;

@RunWith(RobolectricTestRunner.class)
@Config(sdk = 28)
@LooperMode(LooperMode.Mode.PAUSED)
@androidx.annotation.OptIn(markerClass = androidx.media3.common.util.UnstableApi.class)
public class AudioLyricsDialogTest {
    private Context context;
    private ActivityController<Host> controller;
    private ExoPlayer player;
    private FakeRepository repo;
    private MediaItem item;

    @Before public void setup() {
        context = RuntimeEnvironment.getApplication();
        com.vktea.pin.PinGuard.unlock();
        context.getSharedPreferences("session", Context.MODE_PRIVATE).edit()
                .putString("access_token", "synthetic-token").putString("user_id", "41").commit();
        controller = Robolectric.buildActivity(Host.class).setup();
        player = new ExoPlayer.Builder(context).setLooper(Looper.getMainLooper()).build();
        item = new MediaItem.Builder().setMediaId("vk-audio:41_9").setUri("content://synthetic.audio/9").build();
        player.setMediaItem(item);
        repo = new FakeRepository();
    }

    @After public void cleanup() {
        com.vktea.pin.PinGuard.unlock();
        if (player != null) player.release();
        controller.close();
        context.getSharedPreferences("session", Context.MODE_PRIVATE).edit().clear().commit();
        shadowOf(Looper.getMainLooper()).idle();
    }

    @Test public void loadsTextOnlyAfterMatchingMetadataAndPositiveLyricsId() {
        AlertDialog dialog = open();
        assertEquals(context.getString(R.string.audio_lyrics_loading), message(dialog));
        assertEquals("41_9", repo.identities.get(0));
        assertEquals(0, repo.lyricsId);
        repo.byId.onSuccess(Collections.singletonList(track(9, 73)));
        assertEquals(73, repo.lyricsId);
        repo.lyrics.onSuccess("Synthetic lyrics");
        assertEquals("Synthetic lyrics", message(dialog));
        dialog.dismiss();
        shadowOf(Looper.getMainLooper()).idle();
        assertTrue(repo.closed);
    }

    @Test public void missingLyricsDoesNotIssueSecondRequest() {
        AlertDialog dialog = open();
        repo.byId.onSuccess(Collections.singletonList(track(9, 0)));
        assertEquals(context.getString(R.string.audio_lyrics_unavailable), message(dialog));
        assertNull(repo.lyrics);
        dialog.dismiss();
    }

    @Test public void wrongTrackMetadataNeverRequestsLyrics() {
        AlertDialog dialog = open();
        repo.byId.onSuccess(Collections.singletonList(track(10, 73)));
        assertEquals(context.getString(R.string.audio_lyrics_unavailable), message(dialog));
        assertNull(repo.lyrics);
        dialog.dismiss();
    }

    @Test public void changingTracksCancelsAndIgnoresLateMetadata() {
        AlertDialog dialog = open();
        player.setMediaItem(new MediaItem.Builder().setMediaId("vk-audio:41_10").setUri("content://synthetic.audio/10").build());
        shadowOf(Looper.getMainLooper()).idle();
        assertFalse(dialog.isShowing());
        assertTrue(repo.firstRequest.cancelled);
        assertTrue(repo.closed);
        repo.byId.onSuccess(Collections.singletonList(track(9, 73)));
        assertNull(repo.lyrics);
    }

    @Test public void sessionChangeCancelsAndIgnoresLateLyrics() {
        AlertDialog dialog = open();
        repo.byId.onSuccess(Collections.singletonList(track(9, 73)));
        Session.save(context, "another-synthetic-token", "41");
        shadowOf(Looper.getMainLooper()).idle();
        assertFalse(dialog.isShowing());
        assertTrue(repo.lyricsRequest.cancelled);
        repo.lyrics.onSuccess("Late synthetic lyrics");
        assertTrue(repo.closed);
    }

    @Test public void rateLimitIsShownWithoutRetry() {
        AlertDialog dialog = open();
        repo.byId.onError(new VkAudioError(VkAudioError.Kind.RATE_LIMITED));
        assertEquals(context.getString(R.string.audio_lyrics_rate_limited), message(dialog));
        assertNull(repo.lyrics);
        dialog.dismiss();
    }

    @Test public void synchronousMetadataRetainsTheActiveLyricsRequestForCancellation() {
        repo.synchronousMetadata = true;
        AlertDialog dialog = open();
        assertEquals(73, repo.lyricsId);
        dialog.dismiss();
        shadowOf(Looper.getMainLooper()).idle();
        assertTrue(repo.lyricsRequest.cancelled);
        assertTrue(repo.closed);
    }

    @Test public void inlineLyricsUsesTheSameTwoStageLoaderAndCancelsOnClose() {
        TextView text = new TextView(controller.get());
        Runnable cancel = AudioLyricsDialog.showInline(controller.get(), player, item,
                Session.generation(), text, repo);
        assertEquals(context.getString(R.string.audio_lyrics_loading), text.getText().toString());
        repo.byId.onSuccess(Collections.singletonList(track(9, 73)));
        assertEquals(73, repo.lyricsId);
        cancel.run();
        assertTrue(repo.lyricsRequest.cancelled);
        assertTrue(repo.closed);
        text.setText("");
        repo.lyrics.onSuccess("Late synthetic lyrics");
        assertEquals("", text.getText().toString());
    }

    @Test public void inlineSessionChangeClearsTextAndRejectsLateLyrics() {
        TextView text = new TextView(controller.get());
        AudioLyricsDialog.showInline(controller.get(), player, item, Session.generation(), text, repo);
        repo.byId.onSuccess(Collections.singletonList(track(9, 73)));
        repo.lyrics.onSuccess("Synthetic lyrics");
        assertEquals("Synthetic lyrics", text.getText().toString());
        Session.save(context, "new-synthetic-token", "41");
        shadowOf(Looper.getMainLooper()).idle();
        assertEquals("", text.getText().toString());
        assertTrue(repo.closed);
        repo.lyrics.onSuccess("Stale synthetic lyrics");
        assertEquals("", text.getText().toString());
    }

    @Test public void inlinePinLockClearsTextAndRejectsLateLyrics() throws Exception {
        TextView text = new TextView(controller.get());
        AudioLyricsDialog.showInline(controller.get(), player, item, Session.generation(), text, repo);
        repo.byId.onSuccess(Collections.singletonList(track(9, 73)));
        repo.lyrics.onSuccess("Synthetic lyrics");
        java.lang.reflect.Method lock = com.vktea.pin.PinGuard.class.getDeclaredMethod("lockNow");
        lock.setAccessible(true);
        lock.invoke(null);
        shadowOf(Looper.getMainLooper()).idle();
        assertEquals("", text.getText().toString());
        assertTrue(repo.closed);
        repo.lyrics.onSuccess("Stale synthetic lyrics");
        assertEquals("", text.getText().toString());
        com.vktea.pin.PinGuard.unlock();
    }

    @Test public void inlinePinLockBeforeMetadataReturnsNeverRequestsLyrics() throws Exception {
        TextView text = new TextView(controller.get());
        AudioLyricsDialog.showInline(controller.get(), player, item, Session.generation(), text, repo);
        assertNotNull(repo.byId);
        java.lang.reflect.Method lock = com.vktea.pin.PinGuard.class.getDeclaredMethod("lockNow");
        lock.setAccessible(true);
        lock.invoke(null);
        shadowOf(Looper.getMainLooper()).idle();
        assertTrue(repo.firstRequest.cancelled);
        repo.byId.onSuccess(Collections.singletonList(track(9, 73)));
        assertNull(repo.lyrics);
        assertEquals(0, repo.lyricsId);
        assertEquals("", text.getText().toString());
    }

    private AlertDialog open() {
        AudioLyricsDialog.show(controller.get(), player, item, repo);
        return (AlertDialog) ShadowDialog.getLatestDialog();
    }

    private static String message(AlertDialog dialog) {
        return ((TextView) dialog.findViewById(android.R.id.message)).getText().toString();
    }

    private static VkAudioTrack track(long id, long lyrics) {
        return new VkAudioTrack(id, 41, "Synthetic", "Track", 1, "", "", true, lyrics);
    }

    public static class Host extends AppCompatActivity {
        @Override protected void onCreate(Bundle state) {
            setTheme(R.style.Theme_VKTea);
            super.onCreate(state);
        }
    }

    private static final class FakeRequest implements VkAudioRepository.Request {
        boolean cancelled;
        @Override public void cancel() { cancelled = true; }
        @Override public boolean isCanceled() { return cancelled; }
    }

    private static final class FakeRepository implements VkAudioRepository {
        Callback<List<VkAudioTrack>> byId;
        Callback<String> lyrics;
        List<String> identities;
        long lyricsId;
        boolean closed;
        boolean synchronousMetadata;
        final FakeRequest firstRequest = new FakeRequest();
        final FakeRequest lyricsRequest = new FakeRequest();
        @Override public Request getMyAudio(int offset, int count, Callback<VkAudioPage> callback) {
            throw new AssertionError("unexpected catalog request");
        }
        @Override public Request getById(List<String> ids, Callback<List<VkAudioTrack>> callback) {
            identities = ids;
            byId = callback;
            if (synchronousMetadata) callback.onSuccess(Collections.singletonList(track(9, 73)));
            return firstRequest;
        }
        @Override public Request getLyrics(long id, Callback<String> callback) {
            lyricsId = id;
            lyrics = callback;
            return lyricsRequest;
        }
        @Override public void close() { closed = true; }
    }
}
