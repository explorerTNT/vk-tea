package com.vktea.friends;

import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.ImageView;
import android.widget.TextView;

import androidx.annotation.NonNull;
import androidx.core.content.ContextCompat;
import androidx.recyclerview.widget.RecyclerView;

import com.vktea.R;
import com.vktea.ui.AppearanceSettings;
import com.vktea.ui.ClassicRows;
import com.vktea.ui.StyleBCards;
import com.vktea.msg.MessageAvatars;
import com.vktea.util.RuDate;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

public final class FriendsAdapter extends RecyclerView.Adapter<FriendsAdapter.Holder> {
    public interface Listener {
        void openProfile(Friend friend);
        void openChat(Friend friend);
        default void respond(Friend friend, View anchor) { }
    }
    private final Listener listener;
    private final boolean allowChat;
    private boolean cached, requestsEnabled = true;
    private List<Friend> items = Collections.emptyList();

    public FriendsAdapter(Listener listener) {
        this(listener, true);
    }

    public FriendsAdapter(Listener listener, boolean allowChat) {
        this.listener = listener;
        this.allowChat = allowChat;
        setHasStableIds(true);
        setStateRestorationPolicy(StateRestorationPolicy.PREVENT_WHEN_EMPTY);
    }

    public void submit(List<Friend> items) {
        List<Friend> previous = this.items;
        List<Friend> next = Collections.unmodifiableList(new ArrayList<>(items));
        // DiffUtil's worst case can be quadratic for very large changes. VK can
        // return very large friend lists, so bound work on the UI thread.
        if (previous.size() + next.size() > 1500) {
            this.items = Collections.emptyList();
            if (!previous.isEmpty()) notifyItemRangeRemoved(0, previous.size());
            this.items = next;
            if (!next.isEmpty()) notifyItemRangeInserted(0, next.size());
            return;
        }
        androidx.recyclerview.widget.DiffUtil.DiffResult diff = androidx.recyclerview.widget.DiffUtil.calculateDiff(
                new androidx.recyclerview.widget.DiffUtil.Callback() {
                    @Override public int getOldListSize() { return previous.size(); }
                    @Override public int getNewListSize() { return next.size(); }
                    @Override public boolean areItemsTheSame(int oldPos, int newPos) {
                        return previous.get(oldPos).id == next.get(newPos).id;
                    }
                    @Override public boolean areContentsTheSame(int oldPos, int newPos) { return false; }
                }, false);
        this.items = next;
        diff.dispatchUpdatesTo(this);
    }

    public void setCached(boolean value) {
        if (cached != value) { cached = value; if (!items.isEmpty()) notifyItemRangeChanged(0, items.size()); }
    }

    public void setRequestsEnabled(boolean value) {
        if (requestsEnabled != value) { requestsEnabled = value; if (!items.isEmpty()) notifyItemRangeChanged(0, items.size()); }
    }

    @NonNull @Override public Holder onCreateViewHolder(@NonNull ViewGroup parent, int type) {
        View item = LayoutInflater.from(parent.getContext()).inflate(R.layout.item_friend, parent, false);
        if (AppearanceSettings.isStyleB(parent.getContext())) {
            StyleBCards.card(item, true, 12, 4);
            // The individual card replaces the old full-width separator.
            ((ViewGroup) item).getChildAt(1).setVisibility(View.GONE);
        } else {
            ClassicRows.friendRow(item);
        }
        return new Holder(item);
    }

    @Override public void onBindViewHolder(@NonNull Holder holder, int position) {
        Friend friend = items.get(position);
        holder.name.setText(friend.name);
        MessageAvatars.bind(holder.avatar, friend.photo, false);
        // Coffee user_item: в списке друзей только имя; статус и кнопка письма остаются заявкам и современной теме.
        boolean plain = ClassicRows.classic(holder.itemView.getContext()) && allowChat;
        holder.status.setVisibility(plain ? View.GONE : View.VISIBLE);
        holder.online.setVisibility(allowChat && !cached && friend.online ? View.VISIBLE : View.GONE);
        int statusColor = allowChat && !cached && friend.online ? R.color.vk_blue : R.color.post_time;
        holder.status.setTextColor(AppearanceSettings.isStyleB(holder.status.getContext())
                ? com.vktea.ui.TeaColors.get(holder.status.getContext(), statusColor)
                : ContextCompat.getColor(holder.status.getContext(), statusColor));
        if (!allowChat) holder.status.setText(R.string.friends_request_incoming);
        else if (cached) holder.status.setText(R.string.friends_cache_presence_unknown);
        else if (friend.online) holder.status.setText(friend.onlineMobile ? R.string.friends_online_mobile : R.string.friends_online_status);
        else if (friend.lastSeen > 0) holder.status.setText(holder.status.getContext().getString(R.string.friends_last_seen,
                RuDate.format(Math.min(friend.lastSeen, Long.MAX_VALUE / 1000))));
        else holder.status.setText(friend.status.isEmpty() ? holder.status.getContext().getString(R.string.friends_offline_status) : friend.status);
        holder.message.setImageResource(allowChat ? R.drawable.ic_menu_messages : R.drawable.photo_viewer_more);
        holder.message.setContentDescription(holder.message.getContext().getString(
                allowChat ? R.string.friends_write : R.string.friends_request_actions, friend.name));
        holder.message.setVisibility(plain ? View.GONE : View.VISIBLE);
        holder.message.setEnabled(allowChat || requestsEnabled);
        holder.itemView.setOnClickListener(view -> listener.openProfile(friend));
        holder.message.setOnClickListener(allowChat ? view -> listener.openChat(friend) : view -> listener.respond(friend, view));
    }

    @Override public void onViewRecycled(@NonNull Holder holder) {
        MessageAvatars.clear(holder.avatar);
        holder.itemView.setOnClickListener(null);
        holder.message.setOnClickListener(null);
        super.onViewRecycled(holder);
    }

    @Override public long getItemId(int position) { return items.get(position).id; }
    @Override public int getItemCount() { return items.size(); }

    static final class Holder extends RecyclerView.ViewHolder {
        final ImageView avatar;
        final TextView name, status;
        final View online;
        final android.widget.ImageButton message;
        Holder(View view) {
            super(view);
            avatar = view.findViewById(R.id.friend_avatar);
            name = view.findViewById(R.id.friend_name);
            status = view.findViewById(R.id.friend_status);
            online = view.findViewById(R.id.friend_online);
            message = view.findViewById(R.id.friend_message);
        }
    }
}
