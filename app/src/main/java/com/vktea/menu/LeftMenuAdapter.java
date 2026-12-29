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
import java.util.ArrayList;
import java.util.function.Consumer;
import java.util.function.BooleanSupplier;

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
    private Runnable expandFriends, expandGroups, retryFriends, retryGroups;
    private Consumer<Long> openFriend, openGroup;
    private boolean friendsExpanded, friendsLoading, friendsFailed;
    private boolean groupsExpanded, groupsLoading, groupsFailed;
    private List<com.vktea.friends.Friend> friends = Collections.emptyList();
    private List<com.vktea.groups.Group> groups = Collections.emptyList();
    private long birthdayGeneration = -1, friendsGeneration = -1, groupsGeneration = -1;
    private long birthdayEpoch, friendsEpoch, groupsEpoch;

    public LeftMenuAdapter(List<MenuEntry> entries, MenuEntry.Callback callback, int selectedId) {
        this.entries = entries;
        this.callback = callback;
        this.selectedId = selectedId;
        birthdayGeneration = friendsGeneration = groupsGeneration = com.vktea.auth.Session.generation();
    }

    public void setBirthdayActions(Consumer<Long> openProfile, Runnable retry) {
        birthdayProfile = openProfile;
        birthdayRetry = retry;
        birthdayEpoch++;
    }

    public void setExpandableActions(Runnable expandFriends, Runnable expandGroups,
                                     Runnable retryFriends, Runnable retryGroups,
                                     Consumer<Long> openFriend, Consumer<Long> openGroup) {
        this.expandFriends = expandFriends; this.expandGroups = expandGroups;
        this.retryFriends = retryFriends; this.retryGroups = retryGroups;
        this.openFriend = openFriend; this.openGroup = openGroup;
        friendsEpoch++; groupsEpoch++;
        notifySection(R.id.menu_friends); notifySection(R.id.menu_groups);
    }

    public void setFriendsSection(boolean expanded, boolean loading, boolean failed,
                                  List<com.vktea.friends.Friend> items) {
        setFriendsSection(expanded, loading, failed, items, com.vktea.auth.Session.generation());
    }

    public void setFriendsSection(boolean expanded, boolean loading, boolean failed,
                                  List<com.vktea.friends.Friend> items, long sourceGeneration) {
        friendsGeneration = sourceGeneration; friendsEpoch++;
        friendsExpanded = expanded; friendsLoading = loading; friendsFailed = failed;
        friends = new ArrayList<>();
        if (items != null) for (com.vktea.friends.Friend friend : items) {
            if (friend != null && friend.online) {
                friends.add(friend);
                if (friends.size() == 5) break;
            }
        }
        notifySection(R.id.menu_friends);
    }

    public void setGroupsSection(boolean expanded, boolean loading, boolean failed,
                                 List<com.vktea.groups.Group> items) {
        setGroupsSection(expanded, loading, failed, items, com.vktea.auth.Session.generation());
    }

    public void setGroupsSection(boolean expanded, boolean loading, boolean failed,
                                 List<com.vktea.groups.Group> items, long sourceGeneration) {
        groupsGeneration = sourceGeneration; groupsEpoch++;
        groupsExpanded = expanded; groupsLoading = loading; groupsFailed = failed;
        groups = items == null ? Collections.emptyList() : new ArrayList<>(items.subList(0, Math.min(5, items.size())));
        notifySection(R.id.menu_groups);
    }

    private void notifySection(int id) {
        int position = entryPosition(id);
        if (position >= 0) notifyItemChanged(position);
    }

    public void setBirthdays(BirthdayDates.Result result, boolean failed) {
        setBirthdays(result, failed, com.vktea.auth.Session.generation());
    }

    public void setBirthdays(BirthdayDates.Result result, boolean failed, long sourceGeneration) {
        birthdayGeneration = sourceGeneration; birthdayEpoch++;
        birthdays = result.friends;
        birthdaysTomorrow = result.tomorrow;
        birthdaysFailed = failed;
        notifyItemChanged(1);
    }

    public void setHeaderUser(com.vktea.api.User user) {
        setHeaderUser(user, true);
    }

    public void setHeaderUser(com.vktea.api.User user, boolean updateCounters) {
        this.user = user;
        notifyItemChanged(1);
        if (user == null) {
            applyCounter(R.id.menu_friends, 0);
            applyCounter(R.id.menu_messages, 0);
            applyCounter(R.id.menu_feedback, 0);
            applyCounter(R.id.menu_groups, 0);
        } else if (updateCounters && user.counters != null) {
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

    public void setNotificationCounters(int messages, int notifications) {
        applyCounter(R.id.menu_messages, Math.max(0, messages));
        applyCounter(R.id.menu_feedback, Math.max(0, notifications));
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
            HeaderViewHolder h = new HeaderViewHolder(inflater.inflate(
                    com.vktea.ui.AppearanceSettings.isStyleB(parent.getContext())
                            ? R.layout.item_menu_header_style_b : R.layout.item_menu_header, parent, false));
            h.profile.setOnClickListener(v -> {
                if (callback instanceof com.vktea.MainActivity) {
                    ((com.vktea.MainActivity) callback).onMenuHeaderClick();
                }
            });
            return h;
        }
        return new ItemViewHolder(inflater.inflate(com.vktea.ui.AppearanceSettings.isStyleB(parent.getContext())
                ? R.layout.item_menu_entry_style_b : R.layout.item_menu_entry, parent, false));
    }

    @Override
    public void onBindViewHolder(@NonNull RecyclerView.ViewHolder holder, int position) {
        int type = getItemViewType(position);
        if (type == TYPE_STATUS_SPACER) {
            holder.itemView.getLayoutParams().height = topInset;
            holder.itemView.setBackgroundColor(com.vktea.ui.TeaColors.get(holder.itemView.getContext(), R.color.brand_bar));
        } else if (type == TYPE_FOOTER_SPACER) {
            holder.itemView.getLayoutParams().height = bottomInset;
        } else if (type == TYPE_ITEM) {
            MenuEntry e = entries.get(position - 2);
            ((ItemViewHolder) holder).bind(e, e.id == selectedId);
        } else if (type == TYPE_HEADER) {
            HeaderViewHolder header = (HeaderViewHolder) holder;
            header.bind(user);
            long generation = birthdayGeneration, epoch = birthdayEpoch;
            header.bindBirthdays(birthdays, birthdaysTomorrow, birthdaysFailed, birthdayProfile, birthdayRetry,
                    () -> birthdayEpoch == epoch && com.vktea.auth.Session.generation() == generation);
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

    @Override public void onViewRecycled(@NonNull RecyclerView.ViewHolder holder) {
        if (holder instanceof ItemViewHolder) ((ItemViewHolder) holder).clearRows();
        super.onViewRecycled(holder);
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
                           Consumer<Long> openProfile, Runnable retry, BooleanSupplier current) {
            birthdayContainer.setVisibility(failed || !friends.isEmpty() ? View.VISIBLE : View.GONE);
            birthdayTitle.setVisibility(failed ? View.GONE : View.VISIBLE);
            birthdayScroll.setVisibility(failed ? View.GONE : View.VISIBLE);
            birthdayRetry.setVisibility(failed ? View.VISIBLE : View.GONE);
            birthdayRetry.setOnClickListener(failed && retry != null ? v -> { if (current.getAsBoolean()) retry.run(); } : null);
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
                person.setOnClickListener(openProfile == null ? null : v -> { if (current.getAsBoolean()) openProfile.accept(friend.id); });
                ImageView avatar = new ImageView(context);
                int avatarSize = Math.round(40 * context.getResources().getDisplayMetrics().density);
                avatar.setLayoutParams(new android.widget.LinearLayout.LayoutParams(avatarSize, avatarSize));
                avatar.setContentDescription(null);
                com.vktea.msg.MessageAvatars.bind(avatar, friend.photo, false);
                TextView name = new TextView(context);
                name.setText(friend.name);
                name.setTextColor(com.vktea.ui.TeaColors.get(context, R.color.almost_black));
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
            if (cover.getVisibility() == View.GONE) {
                com.bumptech.glide.Glide.with(itemView).clear(cover);
            } else if (user.coverUrl != null && !user.coverUrl.isEmpty()) {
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
        private final View primary, expand, expandedContent;
        private final TextView expandedStatus, expandedRefresh;
        private final android.widget.LinearLayout expandedRows;

        ItemViewHolder(@NonNull View itemView) {
            super(itemView);
            icon = itemView.findViewById(R.id.menu_icon);
            title = itemView.findViewById(R.id.menu_title);
            counter = itemView.findViewById(R.id.menu_counter);
            primary = itemView.findViewById(R.id.menu_entry_primary);
            expand = itemView.findViewById(R.id.menu_expand);
            expandedContent = itemView.findViewById(R.id.menu_expanded_content);
            expandedStatus = itemView.findViewById(R.id.menu_expanded_status);
            expandedRefresh = itemView.findViewById(R.id.menu_expanded_refresh);
            expandedRows = itemView.findViewById(R.id.menu_expanded_rows);
            primary.setOnClickListener(v -> {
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
            boolean styleB = com.vktea.ui.AppearanceSettings.isStyleB(itemView.getContext());
            // Coffee drawer_item_bg: выбранная строка чуть темнее, цвет берётся из палитры темы.
            itemView.setBackgroundColor(selected
                    ? com.vktea.ui.TeaColors.get(itemView.getContext(), R.color.menu_selected_bg)
                    : com.vktea.ui.TeaColors.get(itemView.getContext(), R.color.menu_bg));
            if (styleB) {
                android.graphics.drawable.GradientDrawable surface = new android.graphics.drawable.GradientDrawable();
                surface.setColor(selected ? com.vktea.ui.TeaColors.get(itemView.getContext(), R.color.menu_selected_bg)
                        : android.graphics.Color.TRANSPARENT);
                surface.setCornerRadius(16 * itemView.getResources().getDisplayMetrics().density);
                primary.setBackground(new android.graphics.drawable.RippleDrawable(
                        android.content.res.ColorStateList.valueOf(0x33FFFFFF), surface, null));
            }
            // Coffee leftmenu_icon: у выбранного пункта значок полупрозрачный фирменный синий.
            int brand = com.vktea.ui.TeaColors.get(icon.getContext(), R.color.vk_blue);
            int iconColor = selected ? (!styleB ? (brand & 0x00FFFFFF) | 0xDE000000 : brand)
                    : com.vktea.ui.TeaColors.get(icon.getContext(), R.color.menu_icon_normal);
            icon.setColorFilter(iconColor);
            title.setTextColor(com.vktea.ui.TeaColors.get(title.getContext(),
                    selected ? R.color.vk_blue : R.color.almost_black));
            if (entry.counter > 0) {
                counter.setVisibility(View.VISIBLE);
                counter.setText(styleB ? String.valueOf(entry.counter) : formatCounter(entry.counter));
            } else {
                counter.setVisibility(View.GONE);
            }
            bindSection(entry);
        }

        /** Классика считает как Coffee: тысячи и миллионы сокращаются до 1,23K и 1,23M. */
        static String formatCounter(int count) {
            if (count > 1_000_000) return String.format(java.util.Locale.US, "%.2fM", count / 1_000_000.0);
            if (count > 1000) return String.format(java.util.Locale.US, "%.2fK", count / 1000.0);
            return String.valueOf(count);
        }

        void clearRows() {
            for (int i = 0; i < expandedRows.getChildCount(); i++) {
                View row = expandedRows.getChildAt(i);
                if (row instanceof ViewGroup && ((ViewGroup) row).getChildCount() > 0) {
                    View avatar = ((ViewGroup) row).getChildAt(0);
                    if (avatar instanceof ImageView) com.vktea.msg.MessageAvatars.clear((ImageView) avatar);
                }
                row.setOnClickListener(null);
            }
            expandedRows.removeAllViews();
        }

        private void bindSection(MenuEntry entry) {
            boolean isFriends = entry.id == R.id.menu_friends;
            boolean isGroups = entry.id == R.id.menu_groups;
            Runnable toggle = isFriends ? expandFriends : isGroups ? expandGroups : null;
            boolean expanded = isFriends ? friendsExpanded : isGroups && groupsExpanded;
            long generation = isFriends ? friendsGeneration : groupsGeneration;
            long epoch = isFriends ? friendsEpoch : groupsEpoch;
            BooleanSupplier current = () -> com.vktea.auth.Session.generation() == generation
                    && epoch == (isFriends ? friendsEpoch : groupsEpoch);
            expand.setVisibility(toggle != null ? View.VISIBLE : View.GONE);
            expand.setOnClickListener(toggle == null ? null : v -> { if (current.getAsBoolean()) toggle.run(); });
            expand.setRotation(expanded ? 180 : 0);
            expand.setContentDescription(itemView.getContext().getString(expanded
                    ? R.string.menu_section_collapse : R.string.menu_section_expand,
                    itemView.getContext().getString(entry.titleRes)));
            expandedContent.setVisibility(toggle != null && expanded ? View.VISIBLE : View.GONE);
            clearRows();
            expandedRefresh.setOnClickListener(null);
            if (toggle == null || !expanded) return;
            boolean loading = isFriends ? friendsLoading : groupsLoading;
            boolean failed = isFriends ? friendsFailed : groupsFailed;
            int count = isFriends ? friends.size() : groups.size();
            int status = loading ? R.string.menu_section_loading : failed ? R.string.menu_section_error
                    : count == 0 ? (isFriends ? R.string.menu_section_empty_friends : R.string.menu_section_empty_groups)
                    : isFriends ? R.string.menu_section_online_snapshot : 0;
            expandedStatus.setVisibility(status == 0 ? View.GONE : View.VISIBLE);
            if (status != 0) expandedStatus.setText(status);
            Runnable retry = isFriends ? retryFriends : retryGroups;
            expandedRefresh.setText(failed ? R.string.menu_section_retry : R.string.menu_section_refresh);
            expandedRefresh.setEnabled(!loading && retry != null);
            expandedRefresh.setOnClickListener(retry == null ? null : v -> { if (current.getAsBoolean()) retry.run(); });
            if (loading || failed) return;
            if (isFriends) for (com.vktea.friends.Friend friend : friends) {
                if (friend != null) addRow(friend.id, friend.name, friend.photo, false, friend.online, openFriend, current);
            }
            else for (com.vktea.groups.Group group : groups) {
                if (group != null) addRow(group.id, group.name, group.photo, true, false, openGroup, current);
            }
        }

        private void addRow(long id, String name, String photo, boolean group, boolean online,
                            Consumer<Long> open, BooleanSupplier current) {
            android.content.Context context = itemView.getContext();
            float density = context.getResources().getDisplayMetrics().density;
            android.widget.LinearLayout row = new android.widget.LinearLayout(context);
            row.setOrientation(android.widget.LinearLayout.HORIZONTAL);
            row.setGravity(android.view.Gravity.CENTER_VERTICAL);
            row.setMinimumHeight(Math.round(48 * density));
            row.setPaddingRelative(Math.round(72 * density), 0, Math.round(16 * density), 0);
            android.util.TypedValue background = new android.util.TypedValue();
            context.getTheme().resolveAttribute(android.R.attr.selectableItemBackground, background, true);
            if (background.resourceId != 0) row.setBackgroundResource(background.resourceId);
            row.setOnClickListener(open == null ? null : v -> { if (current.getAsBoolean()) open.accept(id); });
            row.setContentDescription(online ? context.getString(R.string.menu_section_friend_online, name) : name);
            ImageView avatar = new ImageView(context);
            int size = Math.round(32 * density);
            avatar.setLayoutParams(new android.widget.LinearLayout.LayoutParams(size, size));
            avatar.setContentDescription(null);
            com.vktea.msg.MessageAvatars.bind(avatar, photo, group);
            TextView label = new TextView(context);
            android.widget.LinearLayout.LayoutParams lp = new android.widget.LinearLayout.LayoutParams(0, -2, 1);
            lp.setMarginStart(Math.round(12 * density));
            label.setLayoutParams(lp); label.setText(name); label.setSingleLine(true);
            label.setEllipsize(android.text.TextUtils.TruncateAt.END);
            label.setTextColor(com.vktea.ui.TeaColors.get(context, R.color.almost_black));
            label.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
            row.addView(avatar); row.addView(label);
            if (online) {
                TextView dot = new TextView(context); dot.setText("●");
                dot.setTextColor(com.vktea.ui.TeaColors.get(context, R.color.vk_blue));
                dot.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
                row.addView(dot);
            }
            expandedRows.addView(row);
        }
    }
}
