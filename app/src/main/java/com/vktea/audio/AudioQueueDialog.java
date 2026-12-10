package com.vktea.audio;

import android.app.Activity;
import android.content.Context;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.BaseAdapter;
import android.widget.ImageButton;
import android.widget.TextView;
import android.widget.Toast;

import androidx.annotation.Nullable;
import androidx.appcompat.app.AlertDialog;
import androidx.lifecycle.DefaultLifecycleObserver;
import androidx.lifecycle.LifecycleOwner;
import androidx.media3.common.MediaItem;
import androidx.media3.common.Player;
import androidx.media3.common.Timeline;
import androidx.media3.common.util.UnstableApi;

import com.vktea.R;
import com.vktea.auth.Session;

import java.util.ArrayList;
import java.util.List;
import java.util.Objects;

/** One live view of a controller queue. It does not own the player. */
@UnstableApi
final class AudioQueueDialog implements DefaultLifecycleObserver, Player.Listener {
    private final Activity activity;
    private final Player player;
    private final long session;
    private final String userId;
    private final boolean authorized;
    private final QueueAdapter adapter = new QueueAdapter();
    private final Runnable sessionListener = this::checkSession;
    private final List<Row> rows = new ArrayList<>();
    @Nullable private AlertDialog dialog;
    @Nullable private AlertDialog confirm;
    @Nullable private List<Object> pendingOrder;
    private boolean closed;

    private AudioQueueDialog(Activity activity, Player player) {
        this.activity = activity;
        this.player = player;
        Session.Snapshot initial = Session.snapshot(activity);
        session = initial.generation;
        userId = initial.userId;
        authorized = initial.token != null && !initial.token.isEmpty();
    }

    static void show(Activity activity, Player player) {
        if (!player.isCommandAvailable(Player.COMMAND_GET_TIMELINE) || player.getMediaItemCount() == 0) return;
        AudioQueueDialog owner = new AudioQueueDialog(activity, player);
        if (owner.sameSession()) owner.open();
    }

    private void open() {
        snapshot();
        if (rows.isEmpty()) return;
        dialog = new AlertDialog.Builder(activity)
                .setTitle(R.string.audio_queue)
                .setAdapter(adapter, (ignored, position) -> { })
                .setNegativeButton(android.R.string.cancel, null)
                .create();
        dialog.setOnDismissListener(ignored -> close());
        player.addListener(this);
        Session.addChangeListener(sessionListener);
        if (activity instanceof LifecycleOwner) ((LifecycleOwner) activity).getLifecycle().addObserver(this);
        dialog.show();
        if (com.vktea.ui.AppearanceSettings.isStyleB(activity)) {
            android.widget.ListView list = dialog.getListView();
            list.setDivider(null);
            list.setBackgroundColor(0xFF17131D);
            int padding = Math.round(4 * activity.getResources().getDisplayMetrics().density);
            list.setPadding(0, padding, 0, padding);
            list.setClipToPadding(false);
        }
        // Row controls handle selection; AlertDialog's default item click would dismiss first.
        dialog.getListView().setOnItemClickListener((parent, view, position, id) -> {
            Object value = view == null ? null : view.getTag();
            if (value instanceof Row) play((Row) value);
        });
    }

    private boolean sameSession() {
        Session.Snapshot current = Session.snapshot(activity);
        return authorized && userId != null && !userId.isEmpty() && current.token != null && !current.token.isEmpty()
                && current.generation == session && Objects.equals(userId, current.userId);
    }

    private void checkSession() { if (!sameSession()) dismiss(); }

    private void snapshot() {
        rows.clear();
        if (!player.isCommandAvailable(Player.COMMAND_GET_TIMELINE)) return;
        Timeline timeline = player.getCurrentTimeline();
        Timeline.Window window = new Timeline.Window();
        for (int i = 0; i < timeline.getWindowCount(); i++) {
            timeline.getWindow(i, window);
            rows.add(new Row(window.uid, window.mediaItem, i == player.getCurrentMediaItemIndex()));
        }
    }

    private int resolve(Row row) {
        if (!player.isCommandAvailable(Player.COMMAND_GET_TIMELINE)) return -1;
        Timeline timeline = player.getCurrentTimeline();
        Timeline.Window window = new Timeline.Window();
        int found = -1;
        for (int i = 0; i < timeline.getWindowCount(); i++) {
            timeline.getWindow(i, window);
            if (Objects.equals(row.uid, window.uid) && row.item.mediaId.equals(window.mediaItem.mediaId)) {
                if (found != -1) return -1;
                found = i;
            }
        }
        return found;
    }

    private void play(Row row) {
        synchronized (Session.class) {
            if (!canAct() || pendingOrder != null) return;
            int index = resolve(row);
            if (index < 0 || !player.isCommandAvailable(Player.COMMAND_SEEK_TO_MEDIA_ITEM)) { stale(); return; }
            player.seekToDefaultPosition(index);
            if (player.isCommandAvailable(Player.COMMAND_PREPARE)) player.prepare();
            if (player.isCommandAvailable(Player.COMMAND_PLAY_PAUSE)) player.play();
            dismiss();
        }
    }

    private void move(Row row, int direction) {
        synchronized (Session.class) {
            if (!canEdit()) return;
            int from = resolve(row), shown = rows.indexOf(row), targetShown = shown + direction;
            if (from < 0 || shown < 0 || targetShown < 0 || targetShown >= rows.size()) { stale(); return; }
            int to = resolve(rows.get(targetShown));
            if (to != from + direction) { stale(); return; }
            List<Object> expected = currentUids();
            expected.add(to, expected.remove(from));
            pendingOrder = expected;
            adapter.notifyDataSetChanged();
            try {
                player.moveMediaItem(from, to);
                if (pendingOrder != null) Toast.makeText(activity, R.string.queue_pending, Toast.LENGTH_LONG).show();
            }
            catch (RuntimeException ignored) {
                // A disconnected controller may throw after submitting the command.
                // Do not retry until the timeline confirms it or the window is reopened.
                Toast.makeText(activity, R.string.queue_pending, Toast.LENGTH_LONG).show();
            }
        }
    }

    private void remove(Row row) {
        if (!canEdit()) return;
        int initialIndex = resolve(row);
        if (initialIndex < 0) { stale(); return; }
        if (initialIndex == player.getCurrentMediaItemIndex()) {
            Toast.makeText(activity, R.string.queue_cannot_remove_current, Toast.LENGTH_SHORT).show();
            return;
        }
        confirm = new AlertDialog.Builder(activity)
                .setMessage(activity.getString(R.string.queue_remove_confirm, AudioUi.title(activity, row.item)))
                .setNegativeButton(android.R.string.cancel, null)
                .setPositiveButton(R.string.queue_remove_button, (ignored, which) -> {
                    synchronized (Session.class) {
                        if (!canEdit()) return;
                        int index = resolve(row);
                        if (index < 0) { stale(); return; }
                        if (index == player.getCurrentMediaItemIndex()) {
                            Toast.makeText(activity, R.string.queue_cannot_remove_current, Toast.LENGTH_SHORT).show();
                            return;
                        }
                        List<Object> expected = currentUids();
                        expected.remove(index);
                        pendingOrder = expected;
                        adapter.notifyDataSetChanged();
                        try {
                            player.removeMediaItem(index);
                            if (pendingOrder != null) Toast.makeText(activity, R.string.queue_pending, Toast.LENGTH_LONG).show();
                        }
                        catch (RuntimeException failure) {
                            Toast.makeText(activity, R.string.queue_pending, Toast.LENGTH_LONG).show();
                        }
                    }
                }).create();
        confirm.setOnDismissListener(ignored -> confirm = null);
        confirm.show();
    }

    private List<Object> currentUids() {
        List<Object> ids = new ArrayList<>();
        Timeline timeline = player.getCurrentTimeline();
        Timeline.Window window = new Timeline.Window();
        for (int i = 0; i < timeline.getWindowCount(); i++) {
            timeline.getWindow(i, window);
            ids.add(window.uid);
        }
        return ids;
    }

    private boolean canAct() {
        if (closed || activity.isFinishing() || activity.isDestroyed()) return false;
        if (!sameSession()) { dismiss(); return false; }
        return true;
    }
    private boolean canEdit() {
        if (!canAct()) return false;
        if (pendingOrder != null) {
            Toast.makeText(activity, R.string.queue_pending, Toast.LENGTH_LONG).show();
            return false;
        }
        return player.isCommandAvailable(Player.COMMAND_CHANGE_MEDIA_ITEMS)
                && player.isCommandAvailable(Player.COMMAND_GET_TIMELINE);
    }
    private void stale() {
        if (!closed) {
            Toast.makeText(activity, R.string.queue_changed, Toast.LENGTH_SHORT).show();
            snapshot(); adapter.notifyDataSetChanged();
        }
    }

    @Override public void onTimelineChanged(Timeline timeline, int reason) {
        if (closed) return;
        if (!sameSession()) { dismiss(); return; }
        if (pendingOrder != null && pendingOrder.equals(currentUids())) pendingOrder = null;
        snapshot(); adapter.notifyDataSetChanged();
        if (rows.isEmpty()) dismiss();
    }
    @Override public void onMediaItemTransition(@Nullable MediaItem item, int reason) {
        if (!closed) {
            if (!sameSession()) { dismiss(); return; }
            snapshot(); adapter.notifyDataSetChanged();
        }
    }
    @Override public void onAvailableCommandsChanged(Player.Commands commands) {
        if (!closed) {
            if (!sameSession() || !commands.contains(Player.COMMAND_GET_TIMELINE)) dismiss();
            else adapter.notifyDataSetChanged();
        }
    }
    @Override public void onStop(LifecycleOwner owner) { dismiss(); }

    private void dismiss() { if (dialog != null) dialog.dismiss(); else close(); }
    private void close() {
        if (closed) return;
        closed = true;
        if (confirm != null) confirm.dismiss();
        player.removeListener(this);
        Session.removeChangeListener(sessionListener);
        if (activity instanceof LifecycleOwner) ((LifecycleOwner) activity).getLifecycle().removeObserver(this);
        rows.clear();
    }

    private static final class Row {
        final Object uid;
        final MediaItem item;
        final boolean current;
        Row(Object uid, MediaItem item, boolean current) { this.uid = uid; this.item = item; this.current = current; }
    }

    private final class QueueAdapter extends BaseAdapter {
        @Override public int getCount() { return rows.size(); }
        @Override public Row getItem(int position) { return rows.get(position); }
        @Override public long getItemId(int position) { return position; }
        @Override public View getView(int position, View recycled, ViewGroup parent) {
            boolean styleB = com.vktea.ui.AppearanceSettings.isStyleB(activity);
            View view = recycled == null ? LayoutInflater.from(parent.getContext()).inflate(
                    styleB ? R.layout.item_audio_queue_style_b : R.layout.item_audio_queue, parent, false) : recycled;
            Row row = getItem(position);
            view.setTag(row);
            String title = AudioUi.title(activity, row.item);
            TextView titleView = view.findViewById(R.id.queue_title);
            titleView.setText(title);
            titleView.setTextColor(styleB ? row.current ? 0xFFD0A4FF : 0xFFF9F5FB
                    : com.vktea.ui.TeaColors.get(activity, row.current ? R.color.vk_blue : R.color.almost_black));
            ((TextView) view.findViewById(R.id.queue_artist)).setText(AudioUi.artist(activity, row.item));
            if (styleB) {
                View card = view.findViewById(R.id.queue_style_b_card);
                card.setSelected(row.current);
                card.setClipToOutline(true);
                view.findViewById(R.id.queue_style_b_current).setVisibility(row.current ? View.VISIBLE : View.GONE);
                TextView duration = view.findViewById(R.id.queue_style_b_duration);
                long milliseconds = AudioUi.duration(row.item);
                duration.setText(milliseconds > 0 ? AudioUi.formatTime(milliseconds) : "");
                duration.setVisibility(milliseconds > 0 ? View.VISIBLE : View.GONE);
            }
            view.findViewById(R.id.queue_select).setOnClickListener(v -> play(row));
            ImageButton up = view.findViewById(R.id.queue_up), down = view.findViewById(R.id.queue_down);
            ImageButton delete = view.findViewById(R.id.queue_delete);
            if (styleB) {
                android.content.res.ColorStateList tint = android.content.res.ColorStateList.valueOf(0xFFF9F5FB);
                androidx.core.widget.ImageViewCompat.setImageTintList(up, tint);
                androidx.core.widget.ImageViewCompat.setImageTintList(down, tint);
                androidx.core.widget.ImageViewCompat.setImageTintList(delete, tint);
            }
            up.setContentDescription(activity.getString(R.string.queue_move_up, title));
            down.setContentDescription(activity.getString(R.string.queue_move_down, title));
            delete.setContentDescription(activity.getString(R.string.queue_remove, title));
            boolean canEdit = pendingOrder == null && player.isCommandAvailable(Player.COMMAND_CHANGE_MEDIA_ITEMS);
            up.setEnabled(canEdit && position > 0); down.setEnabled(canEdit && position < rows.size() - 1);
            delete.setEnabled(canEdit && !row.current);
            up.setAlpha(up.isEnabled() ? 1f : .3f); down.setAlpha(down.isEnabled() ? 1f : .3f);
            delete.setAlpha(delete.isEnabled() ? 1f : .3f);
            up.setOnClickListener(v -> move(row, -1)); down.setOnClickListener(v -> move(row, 1));
            delete.setOnClickListener(v -> remove(row));
            return view;
        }
    }
}
