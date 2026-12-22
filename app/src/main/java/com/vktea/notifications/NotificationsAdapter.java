package com.vktea.notifications;

import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.ImageView;
import android.widget.TextView;
import androidx.annotation.NonNull;
import androidx.recyclerview.widget.RecyclerView;
import com.vktea.R;
import com.vktea.msg.MessageAvatars;
import com.vktea.util.RuDate;
import java.util.Collections;
import java.util.List;

final class NotificationsAdapter extends RecyclerView.Adapter<NotificationsAdapter.Holder> {
    interface Listener { void open(NotificationEvent event); }
    private final Listener listener;
    private List<NotificationEvent> items = Collections.emptyList();
    NotificationsAdapter(Listener listener) { this.listener = listener; setStateRestorationPolicy(StateRestorationPolicy.PREVENT_WHEN_EMPTY); }
    void submit(List<NotificationEvent> value) {
        if (items == value) return;
        List<NotificationEvent> previous = items;
        if (previous.size() + value.size() > 1500) {
            items = Collections.emptyList();
            if (!previous.isEmpty()) notifyItemRangeRemoved(0, previous.size());
            items = value;
            if (!items.isEmpty()) notifyItemRangeInserted(0, items.size());
            return;
        }
        androidx.recyclerview.widget.DiffUtil.DiffResult diff = androidx.recyclerview.widget.DiffUtil.calculateDiff(
                new androidx.recyclerview.widget.DiffUtil.Callback() {
                    @Override public int getOldListSize() { return previous.size(); }
                    @Override public int getNewListSize() { return value.size(); }
                    @Override public boolean areItemsTheSame(int oldPos, int newPos) {
                        NotificationEvent a = previous.get(oldPos), b = value.get(newPos);
                        return a.date == b.date && java.util.Objects.equals(a.type, b.type)
                                && java.util.Objects.equals(a.actorName, b.actorName)
                                && java.util.Objects.equals(a.url, b.url)
                                && java.util.Objects.equals(a.text, b.text);
                    }
                    @Override public boolean areContentsTheSame(int oldPos, int newPos) { return false; }
                }, false);
        items = value;
        diff.dispatchUpdatesTo(this);
    }
    @NonNull @Override public Holder onCreateViewHolder(@NonNull ViewGroup parent, int type) {
        View item = LayoutInflater.from(parent.getContext()).inflate(R.layout.item_notification, parent, false);
            if (com.vktea.ui.AppearanceSettings.isStyleB(parent.getContext())) {
                com.vktea.ui.StyleBCards.card(item, true, 12, 4);
                ((ViewGroup) item).getChildAt(1).setVisibility(View.GONE);
            }
            return new Holder(item);
    }
    @Override public void onBindViewHolder(@NonNull Holder holder, int position) {
        NotificationEvent event = items.get(position);
        holder.actor.setText(event.actorName == null || event.actorName.isEmpty()
                ? holder.itemView.getContext().getString(R.string.notifications_unknown_actor) : event.actorName);
        holder.action.setText(actionLabel(event.type));
        holder.text.setText(event.text);
        holder.text.setVisibility(event.text == null || event.text.isEmpty() ? View.GONE : View.VISIBLE);
        holder.parent.setText(event.parentText);
        holder.parent.setVisibility(event.parentText == null || event.parentText.isEmpty() ? View.GONE : View.VISIBLE);
        holder.date.setText(event.date > 0 ? RuDate.format(event.date) : "");
        MessageAvatars.bind(holder.avatar, event.actorPhoto, false);
        holder.itemView.setClickable(true);
        holder.itemView.setFocusable(true);
        holder.itemView.setOnClickListener(v -> listener.open(event));
    }
    @Override public void onViewRecycled(@NonNull Holder holder) {
        MessageAvatars.clear(holder.avatar); holder.itemView.setOnClickListener(null); super.onViewRecycled(holder);
    }
    @Override public int getItemCount() { return items.size(); }
    private static int actionLabel(String type) {
        if (type == null) return R.string.notifications_action_other;
        switch (type) {
            case "mention": case "mention_comments": case "mention_comment_photo": case "mention_comment_video":
                return R.string.notifications_action_mention;
            case "comment_post": case "comment_photo": case "comment_video": case "reply_topic":
            case "new_comment": case "new_comment_reply": case "new_story_reply": case "story_reply":
                return R.string.notifications_action_comment;
            case "like_post": case "like_photo": case "like_video": case "like_comment":
            case "new_like": case "like":
                return R.string.notifications_action_like;
            case "copy_post": case "copy_photo": case "copy_video":
            case "new_repost": case "repost": case "new_post_repost":
                return R.string.notifications_action_copy;
            case "follow": case "new_follower": case "followed": return R.string.notifications_action_follow;
            case "friend_accepted": case "accept_friend_request": case "new_friend": case "friend": return R.string.notifications_action_friend;
            case "wall": case "wall_publish": case "new_post": case "post": return R.string.notifications_action_wall;
            default: return R.string.notifications_action_other;
        }
    }
    static final class Holder extends RecyclerView.ViewHolder {
        final ImageView avatar;
        final TextView actor, action, text, parent, date;
        Holder(View view) {
            super(view);
            avatar = view.findViewById(R.id.notification_avatar);
            actor = view.findViewById(R.id.notification_actor);
            action = view.findViewById(R.id.notification_action);
            text = view.findViewById(R.id.notification_text);
            parent = view.findViewById(R.id.notification_parent);
            date = view.findViewById(R.id.notification_date);
        }
    }
}
