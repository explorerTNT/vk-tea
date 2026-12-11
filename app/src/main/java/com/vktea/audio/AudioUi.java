package com.vktea.audio;

import android.app.Activity;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Context;
import android.content.Intent;
import android.net.Uri;
import android.os.Bundle;
import android.view.ContextThemeWrapper;
import android.view.View;
import android.widget.PopupMenu;
import android.widget.Toast;

import androidx.appcompat.app.AlertDialog;
import androidx.annotation.Nullable;
import androidx.media3.common.MediaItem;
import androidx.media3.common.Player;

import com.vktea.R;
import com.vktea.auth.Session;
import com.vktea.ui.AudioPlayerActivity;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.Locale;

/** Shared presentation and user initiated queue actions, independent of a controller connection. */
@androidx.annotation.OptIn(markerClass = androidx.media3.common.util.UnstableApi.class)
public final class AudioUi {
    public static final String EXTRA_DURATION_MS = "audio.duration_ms";
    public static final String EXTRA_BITRATE = "audio.bitrate_bps";
    public static final String EXTRA_FILE_SIZE = "audio.file_size";

    private AudioUi() {}

    public static String title(Context context, MediaItem item) {
        CharSequence text = item == null ? null : item.mediaMetadata.title;
        return text == null || text.toString().trim().isEmpty()
                ? context.getString(R.string.audio_untitled) : text.toString();
    }

    public static String artist(Context context, MediaItem item) {
        CharSequence text = item == null ? null : item.mediaMetadata.artist;
        return text == null || text.toString().trim().isEmpty()
                ? context.getString(R.string.audio_unknown_artist) : text.toString();
    }

    public static long duration(MediaItem item) {
        Bundle extras = item == null ? null : item.mediaMetadata.extras;
        return extras == null ? 0 : Math.max(0, extras.getLong(EXTRA_DURATION_MS, 0));
    }

    public static String formatTime(long milliseconds) {
        long seconds = Math.max(0, milliseconds) / 1000;
        return seconds >= 3600
                ? String.format(Locale.ROOT, "%d:%02d:%02d", seconds / 3600, seconds / 60 % 60, seconds % 60)
                : String.format(Locale.ROOT, "%d:%02d", seconds / 60, seconds % 60);
    }

    public static String mediaId(Uri uri) {
        try {
            byte[] hash = MessageDigest.getInstance("SHA-256")
                    .digest(uri.toString().getBytes(StandardCharsets.UTF_8));
            StringBuilder id = new StringBuilder("local-");
            for (byte value : hash) id.append(String.format(Locale.ROOT, "%02x", value & 255));
            return id.toString();
        } catch (NoSuchAlgorithmException impossible) {
            throw new AssertionError(impossible);
        }
    }

    private static MediaItem source(MediaItem item) {
        if (item == null) return null;
        if (item.localConfiguration != null) return item;
        return AudioSources.find(item.mediaId);
    }

    public static boolean isLocal(MediaItem item) {
        MediaItem original = source(item);
        if (original == null || original.localConfiguration == null) return false;
        Uri uri = original.localConfiguration.uri;
        String authority = uri.getAuthority();
        return "content".equals(uri.getScheme()) && ("media".equals(authority)
                || "com.android.providers.media.documents".equals(authority)
                || "com.android.providers.downloads.documents".equals(authority)
                || "com.android.externalstorage.documents".equals(authority));
    }

    public static boolean canExport(MediaItem item) {
        MediaItem original = source(item);
        return original != null && original.localConfiguration != null
                && "content".equals(original.localConfiguration.uri.getScheme());
    }

    public static boolean canManageOffline(MediaItem item) {
        return item != null && VkAudioIds.isVk(item);
    }

    public static int offlineActionLabel(Context context, MediaItem item) {
        if (!canManageOffline(item)) return R.string.audio_player_download;
        AudioBatchDownload.EntryStatus queued = AudioBatchDownload.status(item.mediaId);
        if (queued == AudioBatchDownload.EntryStatus.WAITING) return R.string.audio_offline_remove_queued;
        if (queued == AudioBatchDownload.EntryStatus.DOWNLOADING) return R.string.audio_offline_cancel;
        if (AudioOfflineCache.isDownloading(item.mediaId)) return R.string.audio_offline_cancel;
        return AudioOfflineCache.isSaved(context, item.mediaId)
                ? R.string.audio_offline_remove : R.string.audio_offline_download;
    }

    public static void manageOffline(Activity activity, MediaItem item) {
        manageOffline(activity, item, null, Session.generation());
    }

    public static void manageOffline(Activity activity, MediaItem item, long expectedGeneration) {
        manageOffline(activity, item, null, expectedGeneration);
    }

    private static void manageOffline(Activity activity, MediaItem item, @Nullable Runnable onChanged,
                                      long expectedGeneration) {
        if (expectedGeneration != Session.generation() || !Session.isAuthorized(activity)) {
            Toast.makeText(activity, R.string.audio_search_session_changed, Toast.LENGTH_SHORT).show();
            return;
        }
        if (!canManageOffline(item)) {
            export(activity, item);
            return;
        }
        Context application = activity.getApplicationContext();
        if (com.vktea.pin.PinGuard.isLocked(application)) {
            Toast.makeText(application, R.string.pin_result_cancelled, Toast.LENGTH_SHORT).show();
            return;
        }
        String id = item.mediaId;
        AudioBatchDownload.EntryStatus queued = AudioBatchDownload.status(id);
        if (queued == AudioBatchDownload.EntryStatus.WAITING || queued == AudioBatchDownload.EntryStatus.DOWNLOADING) {
            AudioBatchDownload.cancelItem(id, expectedGeneration);
        } else if (AudioOfflineCache.isDownloading(id)) {
            AudioOfflineCache.cancel(id, expectedGeneration);
        } else if (AudioOfflineCache.isSaved(application, id)) {
            long removalSession = expectedGeneration;
            long removalPinEpoch = com.vktea.pin.PinGuard.operationEpoch();
            new AlertDialog.Builder(activity).setMessage(R.string.audio_offline_remove_confirm)
                    .setPositiveButton(R.string.audio_offline_remove, (dialog, which) -> {
                        if (!com.vktea.pin.PinGuard.operationAllowed(application, removalPinEpoch)) return;
                        AudioOfflineCache.remove(application, id, removalSession, result -> {
                            if (removalSession != Session.generation()
                                    || !com.vktea.pin.PinGuard.operationAllowed(application, removalPinEpoch)) return;
                            boolean removed = result == AudioOfflineCache.ClearResult.CLEARED;
                            Toast.makeText(application, removed ? R.string.audio_offline_removed : R.string.audio_offline_remove_unavailable,
                                    Toast.LENGTH_SHORT).show();
                            if (removed && onChanged != null) onChanged.run();
                        });
                    }).setNegativeButton(android.R.string.cancel, null).show();
        } else {
            AudioBatchDownload.StartResult result = AudioBatchDownload.start(application,
                    java.util.Collections.singletonList(item), expectedGeneration);
            if (result == AudioBatchDownload.StartResult.STARTED || result == AudioBatchDownload.StartResult.QUEUED) {
                Toast.makeText(application, R.string.audio_offline_queued, Toast.LENGTH_SHORT).show();
                observeOfflineCompletion(application, id, expectedGeneration, onChanged);
            } else {
                int message = result == AudioBatchDownload.StartResult.DUPLICATE ? R.string.audio_offline_already_queued
                        : result == AudioBatchDownload.StartResult.TOO_MANY ? R.string.audio_offline_queue_full
                        : result == AudioBatchDownload.StartResult.BUSY ? R.string.audio_batch_busy : R.string.audio_batch_unavailable;
                Toast.makeText(application, message, Toast.LENGTH_LONG).show();
            }
        }
    }

    private static void observeOfflineCompletion(Context application, String id, long generation, @Nullable Runnable onChanged) {
        AudioBatchDownload.Listener[] observer = new AudioBatchDownload.Listener[1];
        observer[0] = state -> {
            if (generation != Session.generation() || com.vktea.pin.PinGuard.isLocked(application)) {
                AudioBatchDownload.removeListener(observer[0]); return;
            }
            AudioBatchDownload.Entry entry = null;
            for (int i = state.entries.size() - 1; i >= 0; i--) {
                if (state.entries.get(i).mediaId.equals(id)) { entry = state.entries.get(i); break; }
            }
            if (entry == null) { AudioBatchDownload.removeListener(observer[0]); return; }
            if (entry.status == AudioBatchDownload.EntryStatus.SAVED
                    || entry.status == AudioBatchDownload.EntryStatus.ALREADY_SAVED) {
                AudioBatchDownload.removeListener(observer[0]);
                Toast.makeText(application, R.string.audio_offline_saved, Toast.LENGTH_SHORT).show();
                if (onChanged != null) onChanged.run();
            } else if (entry.status == AudioBatchDownload.EntryStatus.FAILED
                    || entry.status == AudioBatchDownload.EntryStatus.CANCELLED) {
                AudioBatchDownload.removeListener(observer[0]);
                if (entry.status == AudioBatchDownload.EntryStatus.FAILED)
                    Toast.makeText(application, entry.error, Toast.LENGTH_LONG).show();
            }
        };
        AudioBatchDownload.observe(observer[0]);
    }

    public static boolean isSaved(Context context, MediaItem item) {
        return VkAudioIds.isVk(item) || item != null && context.getSharedPreferences("audio_marks", Context.MODE_PRIVATE)
                .getBoolean(item.mediaId, false);
    }

    public static boolean canToggleSaved(MediaItem item) { return item != null && !VkAudioIds.isVk(item); }

    public static void toggleSaved(Context context, MediaItem item) {
        if (!canToggleSaved(item)) return;
        boolean value = !isSaved(context, item);
        context.getSharedPreferences("audio_marks", Context.MODE_PRIVATE).edit()
                .putBoolean(item.mediaId, value).apply();
        Toast.makeText(context, value ? R.string.audio_mark_saved : R.string.audio_mark_removed,
                Toast.LENGTH_SHORT).show();
    }

    public static void togglePlay(Player player) {
        if (player.getMediaItemCount() == 0) return;
        if (player.getPlayerError() != null || player.getPlaybackState() == Player.STATE_IDLE) {
            player.prepare();
            player.play();
        } else if (player.getPlaybackState() == Player.STATE_ENDED) {
            player.seekToDefaultPosition();
            player.play();
        } else if (player.getPlayWhenReady()) {
            player.pause();
        } else {
            player.play();
        }
    }

    public static void toggleRepeat(Player player) {
        int mode = player.getRepeatMode();
        player.setRepeatMode(mode == Player.REPEAT_MODE_OFF ? Player.REPEAT_MODE_ALL
                : mode == Player.REPEAT_MODE_ALL ? Player.REPEAT_MODE_ONE : Player.REPEAT_MODE_OFF);
    }

    public static void openPlayer(Context context) {
        context.startActivity(new Intent(context, AudioPlayerActivity.class));
    }

    public static void showActions(Activity activity, View anchor, Player player) {
        showActions(activity, anchor, player, player.getCurrentMediaItemIndex());
    }

    /** Loads the current song's lyrics into a player-owned view; invoke the result to cancel. */
    public static Runnable showLyricsInline(Activity activity, Player player, android.widget.TextView target,
                                             long expectedSession) {
        synchronized (Session.class) {
            MediaItem current = player == null ? null : player.getCurrentMediaItem();
            if (current == null || !VkAudioIds.isVk(current)) {
                target.setText(R.string.audio_lyrics_unavailable);
                return () -> { };
            }
            return AudioLyricsDialog.showInline(activity, player, current, expectedSession, target);
        }
    }

    /** The server may retain a status from a previous process or another client. */
    public static boolean canClearBroadcastStatus() {
        AudioBroadcastController target = AudioBroadcastController.current();
        return target != null && !target.isPending();
    }

    public static void showClearBroadcastStatus(Activity activity, long expectedSession) {
        AudioBroadcastController target = AudioBroadcastController.current();
        if (target == null || target.isPending() || expectedSession != Session.generation()) {
            Toast.makeText(activity, R.string.audio_broadcast_unavailable, Toast.LENGTH_SHORT).show();
            return;
        }
        new AlertDialog.Builder(activity)
                .setTitle(R.string.audio_broadcast_clear_status)
                .setMessage(R.string.audio_broadcast_confirm_clear_status)
                .setNegativeButton(android.R.string.cancel, null)
                .setPositiveButton(R.string.audio_broadcast_clear_status, (dialog, which) -> {
                    if (AudioBroadcastController.current() != target || expectedSession != Session.generation()
                            || !target.setEnabled(false, null)) {
                        Toast.makeText(activity, R.string.audio_broadcast_unavailable, Toast.LENGTH_LONG).show();
                    }
                }).show();
    }

    public static void showActions(Activity activity, View anchor, Player player, int index) {
        if (index < 0 || index >= player.getMediaItemCount()) return;
        MediaItem selected = player.getMediaItemAt(index);
        showItemActions(activity, anchor, player, selected);
    }

    public static void showCatalogActions(Activity activity, View anchor, MediaItem item) {
        showCatalogActions(activity, anchor, item, null);
    }

    public static void showCatalogActions(Activity activity, View anchor, MediaItem item, Runnable onChanged) {
        showItemActions(activity, anchor, null, item, onChanged);
    }

    private static void showItemActions(Activity activity, View anchor, Player player, MediaItem selected) {
        showItemActions(activity, anchor, player, selected, null);
    }

    private static void showItemActions(Activity activity, View anchor, Player player, MediaItem selected,
                                        Runnable onChanged) {
        long menuSessionGeneration = Session.generation();
        PopupMenu popup = new PopupMenu(new ContextThemeWrapper(activity, R.style.Theme_VKTea_AudioPlayer), anchor);
        popup.getMenu().add(0, 1, 0, R.string.audio_save).setCheckable(true)
                .setChecked(isSaved(activity, selected)).setEnabled(canToggleSaved(selected));
        int offlineAction = canManageOffline(selected) ? offlineActionLabel(activity, selected) : R.string.audio_download;
        popup.getMenu().add(0, 2, 1, offlineAction)
                .setEnabled(canManageOffline(selected) || canExport(selected));
        MediaItem current = player == null ? null : player.getCurrentMediaItem();
        popup.getMenu().add(0, 3, 2, R.string.audio_lyrics)
                .setEnabled(VkAudioIds.isVk(selected) && current != null
                        && selected.mediaId.equals(current.mediaId));
        popup.getMenu().add(0, 4, 3, R.string.audio_similar).setEnabled(SimilarTracksRequest.supports(selected));
        popup.getMenu().add(0, 5, 4, R.string.audio_copy_title);
        popup.getMenu().add(0, 6, 5, VkAudioIds.isVk(selected)
                ? R.string.audio_remove_from_queue : R.string.audio_remove).setEnabled(player != null);
        popup.getMenu().add(0, 7, 6, R.string.audio_search_artist)
                .setEnabled(ArtistSearchRequest.usableArtist(activity, selected.mediaMetadata.artist) != null);
        popup.getMenu().add(0, 8, 7, R.string.audio_share);
        if (player != null) popup.getMenu().add(0, 9, 8, R.string.audio_sleep_timer);
        AudioBroadcastController broadcast = AudioBroadcastController.current();
        if (player != null && broadcast != null) {
            boolean enabled = broadcast.isEnabled();
            popup.getMenu().add(0, 10, 9, enabled ? R.string.audio_broadcast_turn_off : R.string.audio_broadcast_turn_on)
                    .setEnabled(!broadcast.isPending() && (enabled || VkAudioIds.isVk(selected)
                            && current != null && selected.mediaId.equals(current.mediaId)));
        }
        popup.setOnMenuItemClickListener(action -> {
            switch (action.getItemId()) {
                case 1: toggleSaved(activity, selected); return true;
                case 2: manageOffline(activity, selected, onChanged, menuSessionGeneration); return true;
                case 3:
                    if (player == null || !VkAudioIds.isVk(selected)) return false;
                    if (Session.generation() != menuSessionGeneration) {
                        Toast.makeText(activity, R.string.audio_lyrics_session_changed, Toast.LENGTH_SHORT).show();
                        return true;
                    }
                    AudioLyricsDialog.show(activity, player, selected, menuSessionGeneration);
                    return true;
                case 4:
                    Intent similar = SimilarTracksRequest.create(activity, selected, menuSessionGeneration);
                    if (similar == null) {
                        Toast.makeText(activity, R.string.audio_lyrics_session_changed, Toast.LENGTH_SHORT).show();
                    } else {
                        activity.startActivity(similar);
                    }
                    return true;
                case 5:
                    ClipboardManager clipboard = (ClipboardManager) activity.getSystemService(Context.CLIPBOARD_SERVICE);
                    clipboard.setPrimaryClip(ClipData.newPlainText(activity.getString(R.string.audio_copy_title),
                            artist(activity, selected) + " — " + title(activity, selected)));
                    return true;
                case 6:
                    if (player == null) return false;
                    // Resolve the captured ID again: playback may have changed while the menu was open.
                    for (int i = 0; i < player.getMediaItemCount(); i++) {
                        if (player.getMediaItemAt(i).mediaId.equals(selected.mediaId)) {
                            player.removeMediaItem(i);
                            break;
                        }
                    }
                    return true;
                case 7:
                    Intent artistSearch = ArtistSearchRequest.create(activity, selected.mediaMetadata.artist,
                            menuSessionGeneration);
                    if (artistSearch == null) {
                        Toast.makeText(activity, R.string.audio_lyrics_session_changed, Toast.LENGTH_SHORT).show();
                    } else {
                        activity.startActivity(artistSearch);
                    }
                    return true;
                case 8:
                    Intent share = new Intent(Intent.ACTION_SEND).setType("text/plain")
                            .putExtra(Intent.EXTRA_TEXT, artist(activity, selected) + " — " + title(activity, selected));
                    activity.startActivity(Intent.createChooser(share, activity.getString(R.string.audio_share)));
                    return true;
                case 9:
                    showSleepTimer(activity);
                    return true;
                case 10:
                    AudioBroadcastController target = AudioBroadcastController.current();
                    if (target == null || target != broadcast || Session.generation() != menuSessionGeneration) {
                        Toast.makeText(activity, R.string.audio_broadcast_unavailable, Toast.LENGTH_SHORT).show();
                        return true;
                    }
                    boolean turnOn = !target.isEnabled();
                    new AlertDialog.Builder(activity)
                            .setTitle(turnOn ? R.string.audio_broadcast_turn_on : R.string.audio_broadcast_turn_off)
                            .setMessage(turnOn ? R.string.audio_broadcast_confirm_on : R.string.audio_broadcast_confirm_off)
                            .setNegativeButton(android.R.string.cancel, null)
                            .setPositiveButton(turnOn ? R.string.audio_broadcast_turn_on : R.string.audio_broadcast_turn_off,
                                    (dialog, which) -> {
                                        if (AudioBroadcastController.current() != target
                                                || Session.generation() != menuSessionGeneration
                                                || !target.setEnabled(turnOn, selected.mediaId)) {
                                            Toast.makeText(activity, R.string.audio_broadcast_unavailable, Toast.LENGTH_LONG).show();
                                        }
                                    }).show();
                    return true;
                default: return false;
            }
        });
        popup.show();
    }

    private static void showSleepTimer(Activity activity) {
        long remaining = AudioSleepTimer.remaining(activity);
        String status = remaining == AudioSleepTimer.END_OF_TRACK
                ? activity.getString(R.string.audio_sleep_end_active)
                : remaining > 0 ? activity.getString(R.string.audio_sleep_minutes_active,
                        Math.max(1L, (remaining + 59_999) / 60_000))
                : activity.getString(R.string.audio_sleep_off_active);
        new AlertDialog.Builder(activity)
                .setTitle(activity.getString(R.string.audio_sleep_title, status))
                .setItems(R.array.audio_sleep_options, (dialog, index) -> {
                    long[] values = {15 * 60_000L, 30 * 60_000L, 45 * 60_000L,
                            60 * 60_000L, AudioSleepTimer.END_OF_TRACK, AudioSleepTimer.OFF};
                    if (index < 0 || index >= values.length) return;
                    AudioSleepTimer.request(activity, values[index]);
                    Toast.makeText(activity, values[index] == AudioSleepTimer.OFF
                            ? R.string.audio_sleep_cancelled : R.string.audio_sleep_started,
                            Toast.LENGTH_SHORT).show();
                }).setNegativeButton(android.R.string.cancel, null).show();
    }

    public static void showQueue(Activity activity, Player player) {
        AudioQueueDialog.show(activity, player);
    }

    public static void export(Activity activity, MediaItem item) {
        MediaItem original = source(item);
        if (original == null || original.localConfiguration == null
                || !"content".equals(original.localConfiguration.uri.getScheme())) {
            Toast.makeText(activity, R.string.audio_export_unavailable, Toast.LENGTH_SHORT).show();
            return;
        }
        activity.startActivity(new Intent(activity, AudioExportActivity.class)
                .putExtra("media_id", item.mediaId));
    }
}
