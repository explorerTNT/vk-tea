package com.vktea.menu;

import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.ImageView;
import android.widget.TextView;

import androidx.annotation.NonNull;
import androidx.core.content.ContextCompat;
import androidx.recyclerview.widget.RecyclerView;

import com.vktea.R;

import java.util.List;
import java.util.Collections;
import java.util.function.Consumer;

public class LeftMenuAdapter extends RecyclerView.Adapter<RecyclerView.ViewHolder> {

    private static final int TYPE_STATUS_SPACER = 0;
    private static final int TYPE_HEADER = 1;
    private static final int TYPE_ITEM = 2;
    private static final int TYPE_FOOTER_SPACER = 3;

    private final List<MenuEntry> entries;
    private final MenuEntry.Callback callback;
    private int selectedId;
    private int topInset;
    private int bottomInset;
    private com.vktea.api.User user;
    private List<com.vktea.friends.Friend> birthdays = Collections.emptyList();
    private boolean birthdaysTomorrow, birthdaysFailed;
    private Consumer<Long> birthdayProfile;
    private Runnable birthdayRetry;

    public LeftMenuAdapter(List<MenuEntry> entries, MenuEntry.Callback callback, int selectedId) {
        this.entries = entries;
        this.callback = callback;
        this.selectedId = selectedId;
    }

    public void setBirthdayActions(Consumer<Long> openProfile, Runnable retry) {
        birthdayProfile = openProfile;
        birthdayRetry = retry;
    }

    public void setBirthdays(BirthdayDates.Result result, boolean failed) {
        birthdays = result.friends;
        birthdaysTomorrow = result.tomorrow;
        birthdaysFailed = failed;
        notifyItemChanged(1);
    }

    public void setHeaderUser(com.vktea.api.User user) {
        this.user = user;
        notifyItemChanged(1);
        if (user == null) {
            applyCounter(R.id.menu_friends, 0);
            applyCounter(R.id.menu_messages, 0);
            applyCounter(R.id.menu_feedback, 0);
            applyCounter(R.id.menu_groups, 0);
        } else if (user.counters != null) {
            applyCounter(R.id.menu_friends, user.counters.friends);
            applyCounter(R.id.menu_messages, user.counters.messages);
            applyCounter(R.id.menu_feedback, user.counters.notifications);
            applyCounter(R.id.menu_groups, user.counters.groups);
        }
    }

    private void applyCounter(int menuId, int value) {
        for (int i = 0; i < entries.size(); i++) {
            MenuEntry e = entries.get(i);
            if (e.id == menuId && e.counter != value) {
                e.counter = value;
                notifyItemChanged(i + 2);
            }
        }
    }

    public void setSystemInsets(int top, int bottom) {
        if (topInset != top || bottomInset != bottom) {
            topInset = top;
            bottomInset = bottom;
            notifyItemChanged(0);
            notifyItemChanged(getItemCount() - 1);
        }
    }

    public void setSelectedId(int id) {
        if (selectedId != id) {
            int old = selectedId;
            selectedId = id;
            int p = entryPosition(old);
            if (p >= 0) {
                notifyItemChanged(p);
            }
            p = entryPosition(id);
            if (p >= 0) {
                notifyItemChanged(p);
            }
        }
    }

    /** Reorders the existing entries, preserving counters and the selected item. */
    public void applyOrder(List<MenuEntry> ordered) {
        for (int i = 0; i < ordered.size() && i < entries.size(); i++) {
            int source = entries.indexOf(ordered.get(i));
            if (source >= 0 && source != i) {
                entries.add(i, entries.remove(source));
                notifyItemMoved(source + 2, i + 2);
            }
        }
    }

    private int entryPosition(int id) {
        for (int i = 0; i < entries.size(); i++) {
            if (entries.get(i).id == id) {
                return i + 2;
            }
        }
        return -1;
    }

    @NonNull
    @Override
    public RecyclerView.ViewHolder onCreateViewHolder(@NonNull ViewGroup parent, int viewType) {
        LayoutInflater inflater = LayoutInflater.from(parent.getContext());
        if (viewType == TYPE_STATUS_SPACER || viewType == TYPE_FOOTER_SPACER) {
            View v = new View(parent.getContext());
            v.setLayoutParams(new RecyclerView.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0));
            return new SpacerViewHolder(v, viewType);
        }
        if (viewType == TYPE_HEADER) {
            HeaderViewHolder h = new HeaderViewHolder(inflater.inflate(R.layout.item_menu_header, parent, false));
            h.profile.setOnClickListener(v -> {
                if (callback instanceof com.vktea.MainActivity) {
                    ((com.vktea.MainActivity) callback).onMenuHeaderClick();
                }
            });
            return h;
        }
        return new ItemViewHolder(inflater.inflate(R.layout.item_menu_entry, parent, false));
    }

    @Override
    public void onBindViewHolder(@NonNull RecyclerView.ViewHolder holder, int position) {
        int type = getItemViewType(position);
        if (type == TYPE_STATUS_SPACER) {
            holder.itemView.getLayoutParams().height = topInset;
            holder.itemView.setBackgroundColor(ContextCompat.getColor(holder.itemView.getContext(), R.color.vk_blue));
        } else if (type == TYPE_FOOTER_SPACER) {
            holder.itemView.getLayoutParams().height = bottomInset;
        } else if (type == TYPE_ITEM) {
            MenuEntry e = entries.get(position - 2);
            ((ItemViewHolder) holder).bind(e, e.id == selectedId);
        } else if (type == TYPE_HEADER) {
            HeaderViewHolder header = (HeaderViewHolder) holder;
            header.bind(user);
            header.bindBirthdays(birthdays, birthdaysTomorrow, birthdaysFailed, birthdayProfile, birthdayRetry);
        }
    }

    @Override
    public int getItemCount() {
        return entries.size() + 3;
    }

    @Override
    public int getItemViewType(int position) {
        if (position == 0) {
            return TYPE_STATUS_SPACER;
        }
        if (position == getItemCount() - 1) {
            return TYPE_FOOTER_SPACER;
        }
        return position == 1 ? TYPE_HEADER : TYPE_ITEM;
    }

    static class SpacerViewHolder extends RecyclerView.ViewHolder {

        SpacerViewHolder(@NonNull View itemView, int type) {
            super(itemView);
            itemView.setTag(type);
        }
    }

    static class HeaderViewHolder extends RecyclerView.ViewHolder {

        private final android.widget.TextView name;
        private final android.widget.TextView status;
        private final android.widget.ImageView avatar;
        private final android.widget.ImageView cover;
        final View profile;
        private final View birthdayContainer, birthdayScroll;
        private final TextView birthdayTitle, birthdayRetry;
        private final android.widget.LinearLayout birthdayPeople;

        HeaderViewHolder(@NonNull View itemView) {
            super(itemView);
            name = itemView.findViewById(R.id.menu_header_name);
            status = itemView.findViewById(R.id.menu_header_status);
            avatar = itemView.findViewById(R.id.menu_header_avatar);
            cover = itemView.findViewById(R.id.menu_header_cover);
            profile = itemView.findViewById(R.id.menu_header_profile);
            birthdayContainer = itemView.findViewById(R.id.menu_birthdays);
            birthdayScroll = itemView.findViewById(R.id.menu_birthdays_scroll);
            birthdayTitle = itemView.findViewById(R.id.menu_birthdays_title);
            birthdayRetry = itemView.findViewById(R.id.menu_birthdays_retry);
            birthdayPeople = itemView.findViewById(R.id.menu_birthdays_people);
        }

        void bindBirthdays(List<com.vktea.friends.Friend> friends, boolean tomorrow, boolean failed,
                           Consumer<Long> openProfile, Runnable retry) {
            birthdayContainer.setVisibility(failed || !friends.isEmpty() ? View.VISIBLE : View.GONE);
            birthdayTitle.setVisibility(failed ? View.GONE : View.VISIBLE);
            birthdayScroll.setVisibility(failed ? View.GONE : View.VISIBLE);
            birthdayRetry.setVisibility(failed ? View.VISIBLE : View.GONE);
            birthdayRetry.setOnClickListener(failed && retry != null ? v -> retry.run() : null);
            for (int i = 0; i < birthdayPeople.getChildCount(); i++) {
                View old = birthdayPeople.getChildAt(i);
                if (old instanceof android.widget.LinearLayout) {
                    View avatar = ((android.widget.LinearLayout) old).getChildAt(0);
                    if (avatar instanceof ImageView) com.vktea.msg.MessageAvatars.clear((ImageView) avatar);
                }
            }
            birthdayPeople.removeAllViews();
            if (failed || friends.isEmpty()) return;
            birthdayTitle.setText(tomorrow ? R.string.menu_birthdays_tomorrow : R.string.menu_birthdays_today);
            android.content.Context context = itemView.getContext();
            int padding = Math.round(16 * context.getResources().getDisplayMetrics().density);
            int minHeight = Math.round(48 * context.getResources().getDisplayMetrics().density);
            android.util.TypedValue background = new android.util.TypedValue();
            context.getTheme().resolveAttribute(android.R.attr.selectableItemBackground, background, true);
            for (com.vktea.friends.Friend friend : friends) {
                android.widget.LinearLayout person = new android.widget.LinearLayout(context);
                person.setOrientation(android.widget.LinearLayout.VERTICAL);
                person.setGravity(android.view.Gravity.CENTER_HORIZONTAL);
                person.setPaddingRelative(padding, 4, padding, 4);
                person.setMinimumHeight(minHeight);
                person.setContentDescription(context.getString(R.string.menu_birthday_profile, friend.name));
                if (background.resourceId != 0) person.setBackgroundResource(background.resourceId);
                person.setOnClickListener(openProfile == null ? null : v -> openProfile.accept(friend.id));
                ImageView avatar = new ImageView(context);
                int avatarSize = Math.round(40 * context.getResources().getDisplayMetrics().density);
                avatar.setLayoutParams(new android.widget.LinearLayout.LayoutParams(avatarSize, avatarSize));
                avatar.setContentDescription(null);
                com.vktea.msg.MessageAvatars.bind(avatar, friend.photo, false);
                TextView name = new TextView(context);
                name.setText(friend.name);
                name.setTextColor(ContextCompat.getColor(context, R.color.almost_black));
                name.setTextSize(12);
                name.setMaxWidth(Math.round(100 * context.getResources().getDisplayMetrics().density));
                name.setSingleLine(true);
                name.setEllipsize(android.text.TextUtils.TruncateAt.END);
                name.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
                person.addView(avatar);
                person.addView(name);
                birthdayPeople.addView(person);
            }
        }

        void bind(com.vktea.api.User user) {
            if (user == null) {
                com.bumptech.glide.Glide.with(itemView).clear(avatar);
                com.bumptech.glide.Glide.with(itemView).clear(cover);
                avatar.setImageDrawable(null);
                cover.setImageResource(R.drawable.bg_profile_cover);
                name.setText(R.string.menu_user_name);
                status.setText(R.string.menu_user_status);
                return;
            }
            name.setText(user.fullName());
            if (user.status != null && !user.status.isEmpty()) {
                status.setText(user.status);
            } else status.setText(R.string.menu_user_status);
            if (user.photo200 != null && !user.photo200.isEmpty()) {
                com.bumptech.glide.Glide.with(itemView)
                        .load(user.photo200)
                        .apply(com.bumptech.glide.request.RequestOptions.circleCropTransform())
                        .into(avatar);
            } else { com.bumptech.glide.Glide.with(itemView).clear(avatar); avatar.setImageDrawable(null); }
            if (user.coverUrl != null && !user.coverUrl.isEmpty()) {
                com.bumptech.glide.Glide.with(itemView)
                        .load(user.coverUrl)
                        .into(cover);
            } else { com.bumptech.glide.Glide.with(itemView).clear(cover); cover.setImageResource(R.drawable.bg_profile_cover); }
        }
    }

    class ItemViewHolder extends RecyclerView.ViewHolder {

        private final ImageView icon;
        private final TextView title;
        private final TextView counter;

        ItemViewHolder(@NonNull View itemView) {
            super(itemView);
            icon = itemView.findViewById(R.id.menu_icon);
            title = itemView.findViewById(R.id.menu_title);
            counter = itemView.findViewById(R.id.menu_counter);
            itemView.setOnClickListener(v -> {
                int pos = getAdapterPosition();
                if (pos != RecyclerView.NO_POSITION && callback != null) {
                    MenuEntry e = entries.get(pos - 2);
                    setSelectedId(e.id);
                    callback.onMenuClick(e);
                }
            });
        }

        void bind(MenuEntry entry, boolean selected) {
            icon.setImageResource(entry.iconRes);
            title.setText(entry.titleRes);
            itemView.setBackgroundColor(selected
                    ? ContextCompat.getColor(itemView.getContext(), R.color.menu_selected_bg)
                    : ContextCompat.getColor(itemView.getContext(), R.color.menu_bg));
            int iconColor = selected
                    ? ContextCompat.getColor(icon.getContext(), R.color.vk_blue)
                    : ContextCompat.getColor(icon.getContext(), R.color.menu_icon_normal);
            icon.setColorFilter(iconColor);
            title.setTextColor(ContextCompat.getColor(title.getContext(),
                    selected ? R.color.vk_blue : R.color.almost_black));
            if (entry.counter > 0) {
                counter.setVisibility(View.VISIBLE);
                counter.setText(String.valueOf(entry.counter));
            } else {
                counter.setVisibility(View.GONE);
            }
        }
    }
}
