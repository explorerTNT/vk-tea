package com.vktea.audio;

import android.app.Activity;
import android.widget.Toast;
import android.widget.TextView;

import androidx.appcompat.app.AlertDialog;
import androidx.lifecycle.DefaultLifecycleObserver;
import androidx.lifecycle.LifecycleOwner;
import androidx.media3.common.MediaItem;
import androidx.media3.common.Player;

import com.vktea.R;
import com.vktea.auth.Session;
import com.vktea.audio.catalog.VkAudioError;
import com.vktea.audio.catalog.VkAudioRepository;
import com.vktea.audio.catalog.VkAudioTrack;

import java.util.Collections;
import java.util.List;
import java.util.Objects;

/** The dialog owns both cancellable requests and never keeps a resolved URL. */
final class AudioLyricsDialog implements DefaultLifecycleObserver {
    private final Activity activity;
    private final Player player;
    private final MediaItem item;
    private final VkAudioRepository repository;
    private final long sessionGeneration;
    private final String sessionUser;
    private final long pinEpoch;
    private TextView inlineTarget;
    private AlertDialog dialog;
    private VkAudioRepository.Request pending;
    private boolean closed;
    private long requestGeneration;
    private final Runnable sessionListener = this::invalidateInline;
    private final Runnable lockListener = this::invalidateInline;
    private final Player.Listener playerListener = new Player.Listener() {
        @Override public void onMediaItemTransition(MediaItem current, int reason) {
            if (current == null || !item.mediaId.equals(current.mediaId)) dismiss();
        }
    };

    private AudioLyricsDialog(Activity activity, Player player, MediaItem item, VkAudioRepository repository,
                              long expectedGeneration) {
        this.activity = activity;
        this.player = player;
        this.item = item;
        this.repository = repository;
        Session.Snapshot session = Session.snapshot(activity);
        sessionGeneration = expectedGeneration;
        sessionUser = session.userId;
        pinEpoch = com.vktea.pin.PinGuard.operationEpoch();
    }

    /** Same guarded, cancellable loader as the dialog, rendered in the player's text tab. */
    static Runnable showInline(Activity activity, Player player, MediaItem item, long expectedGeneration,
                               TextView target) {
        return showInline(activity, player, item, expectedGeneration, target, VkAudioRepository.create(activity));
    }

    static Runnable showInline(Activity activity, Player player, MediaItem item, long expectedGeneration,
                               TextView target, VkAudioRepository repository) {
        synchronized (Session.class) {
            AudioLyricsDialog owner = new AudioLyricsDialog(activity, player, item, repository, expectedGeneration);
            owner.inlineTarget = target;
            if (!owner.isCurrent() || com.vktea.pin.PinGuard.isLocked(activity)) {
                repository.close();
                target.setText(Session.generation() != expectedGeneration
                        ? R.string.audio_lyrics_session_changed : R.string.audio_lyrics_unavailable);
                return () -> { };
            }
            owner.open();
            return owner::close;
        }
    }

    static void show(Activity activity, Player player, MediaItem item, long expectedGeneration) {
        show(activity, player, item, VkAudioRepository.create(activity), expectedGeneration);
    }

    static void show(Activity activity, Player player, MediaItem item, VkAudioRepository repository) {
        show(activity, player, item, repository, Session.generation());
    }

    private static void show(Activity activity, Player player, MediaItem item, VkAudioRepository repository,
                             long expectedGeneration) {
        synchronized (Session.class) {
            AudioLyricsDialog owner = new AudioLyricsDialog(activity, player, item, repository, expectedGeneration);
            if (!owner.isCurrent()) {
                repository.close();
                Toast.makeText(activity, Session.generation() != expectedGeneration
                        ? R.string.audio_lyrics_session_changed : R.string.audio_lyrics_track_changed,
                        Toast.LENGTH_SHORT).show();
                return;
            }
            owner.open();
        }
    }

    private void open() {
        if (inlineTarget == null) {
            dialog = new AlertDialog.Builder(activity)
                    .setTitle(R.string.audio_lyrics)
                    .setMessage(R.string.audio_lyrics_loading)
                    .setNegativeButton(android.R.string.cancel, null)
                    .create();
            dialog.setOnDismissListener(ignored -> close());
        }
        player.addListener(playerListener);
        Session.addChangeListener(sessionListener);
        if (inlineTarget != null) com.vktea.pin.PinGuard.addLockListener(lockListener);
        if (activity instanceof LifecycleOwner) {
            ((LifecycleOwner) activity).getLifecycle().addObserver(this);
        }
        if (dialog != null) dialog.show(); else setMessage(R.string.audio_lyrics_loading);
        String id = AudioSources.apiId(activity.getApplicationContext(), item.mediaId);
        if (id == null) { setMessage(R.string.audio_lyrics_unavailable); return; }
        final long metadataGeneration = ++requestGeneration;
        VkAudioRepository.Callback<List<VkAudioTrack>> metadataCallback = new VkAudioRepository.Callback<List<VkAudioTrack>>() {
            @Override public void onSuccess(List<VkAudioTrack> tracks) {
                if (!currentRequest(metadataGeneration)) return;
                pending = null;
                VkAudioTrack found = null;
                for (VkAudioTrack track : tracks) {
                    if (track != null && item.mediaId.equals(track.mediaId())) { found = track; break; }
                }
                if (found == null || found.lyricsId <= 0) {
                    requestGeneration++;
                    setMessage(R.string.audio_lyrics_unavailable);
                    return;
                }
                final long lyricsId = found.lyricsId;
                dispatchGuarded(() -> {
                    if (!currentRequest(metadataGeneration)) return;
                    long lyricsGeneration = ++requestGeneration;
                    VkAudioRepository.Request lyricsRequest = repository.getLyrics(lyricsId, new VkAudioRepository.Callback<String>() {
                        @Override public void onSuccess(String text) {
                            if (!currentRequest(lyricsGeneration)) return;
                            pending = null;
                            requestGeneration++;
                            setMessageText(text == null || text.trim().isEmpty()
                                    ? activity.getString(R.string.audio_lyrics_unavailable) : text);
                        }
                        @Override public void onError(VkAudioError error) {
                            if (!currentRequest(lyricsGeneration)) return;
                            pending = null;
                            requestGeneration++;
                            showError(error);
                        }
                    });
                    retainRequest(lyricsGeneration, lyricsRequest);
                });
            }
            @Override public void onError(VkAudioError error) {
                if (!currentRequest(metadataGeneration)) return;
                pending = null;
                requestGeneration++;
                showError(error);
            }
        };
        dispatchGuarded(() -> {
            if (!currentRequest(metadataGeneration)) return;
            VkAudioRepository.Request started = repository.getById(Collections.singletonList(id), metadataCallback);
            retainRequest(metadataGeneration, started);
        });
    }

    /** Serialize request dispatch with both session changes and a PIN lock. */
    private void dispatchGuarded(Runnable operation) {
        synchronized (Session.class) {
            if (inlineTarget == null) { operation.run(); return; }
            try {
                boolean allowed = com.vktea.pin.PinGuard.commitIfAllowed(activity, pinEpoch, () -> {
                    if (!closed && isCurrent()) operation.run();
                });
                if (!allowed && !closed) invalidateInline();
            } catch (Exception failure) {
                if (!closed) { setMessage(R.string.audio_lyrics_error); close(); }
            }
        }
    }

    private boolean isCurrent() {
        if (activity.isFinishing() || activity.isDestroyed() || item == null || !VkAudioIds.isVk(item)) return false;
        Session.Snapshot session = Session.snapshot(activity);
        MediaItem current = player.getCurrentMediaItem();
        return session.generation == sessionGeneration && session.token != null && !session.token.isEmpty()
                && sessionUser != null && !sessionUser.isEmpty() && sessionUser.equals(session.userId)
                && current != null && Objects.equals(item.mediaId, current.mediaId)
                && (inlineTarget == null || com.vktea.pin.PinGuard.operationAllowed(activity, pinEpoch));
    }

    private boolean valid() {
        if (closed) return false;
        if (!isCurrent()) { dismiss(); return false; }
        return true;
    }

    private boolean currentRequest(long generation) { return generation == requestGeneration && valid(); }

    private void retainRequest(long generation, VkAudioRepository.Request request) {
        if (generation == requestGeneration && !closed) pending = request;
        else if (request != null) request.cancel();
    }

    private void showError(VkAudioError error) {
        if (!valid()) return;
        setMessage(error != null && error.kind == VkAudioError.Kind.RATE_LIMITED
                ? R.string.audio_lyrics_rate_limited : R.string.audio_lyrics_error);
    }

    private void setMessage(int message) { setMessageText(activity.getString(message)); }
    private void setMessageText(String text) {
        if (closed) return;
        if (dialog != null) { dialog.setMessage(text); return; }
        synchronized (Session.class) {
            if (closed || inlineTarget == null || !isCurrent()) return;
            try {
                com.vktea.pin.PinGuard.commitIfAllowed(activity, pinEpoch, () -> {
                    if (!closed && inlineTarget != null) inlineTarget.setText(text);
                });
            } catch (Exception ignored) { /* Do not show a stale response. */ }
        }
    }

    private void invalidateInline() {
        if (inlineTarget != null) inlineTarget.setText("");
        dismiss();
    }

    private void dismiss() {
        if (dialog != null) dialog.dismiss();
        else { setMessage(R.string.audio_lyrics_track_changed); close(); }
    }

    @Override public void onStop(LifecycleOwner owner) { dismiss(); }

    private void close() {
        if (closed) return;
        closed = true;
        requestGeneration++;
        if (pending != null) pending.cancel();
        repository.close();
        player.removeListener(playerListener);
        Session.removeChangeListener(sessionListener);
        com.vktea.pin.PinGuard.removeLockListener(lockListener);
        if (activity instanceof LifecycleOwner) {
            ((LifecycleOwner) activity).getLifecycle().removeObserver(this);
        }
        inlineTarget = null;
    }
}
