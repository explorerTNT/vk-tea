package com.vktea.friends;

import android.content.Context;
import android.content.Intent;
import android.os.Bundle;
import android.text.Editable;
import android.text.TextWatcher;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.view.inputmethod.InputMethodManager;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.appcompat.widget.PopupMenu;
import androidx.appcompat.app.AlertDialog;
import androidx.fragment.app.Fragment;
import androidx.lifecycle.ViewModelProvider;
import androidx.recyclerview.widget.LinearLayoutManager;
import androidx.recyclerview.widget.RecyclerView;
import androidx.swiperefreshlayout.widget.SwipeRefreshLayout;

import com.google.android.material.tabs.TabLayout;
import com.vktea.MainActivity;
import com.vktea.R;
import com.vktea.feed.ProfileFragment;
import com.vktea.msg.ChatActivity;
import com.vktea.auth.Session;

import java.util.List;

/** Friend directory; mutations require an explicit action and confirmation. */
public class FriendsFragment extends Fragment {
    private FriendsViewModel model;
    private FriendRequestsViewModel requests;
    private FriendsAdapter adapter;
    private FriendsAdapter requestsAdapter;
    private TabLayout tabs;
    private EditText search;
    private TextView empty, notice, cacheNotice, listSelector;
    private View emptyState, loading, noticeRow, clear, searchRow, requestsMore;
    private RecyclerView list;
    private SwipeRefreshLayout refresh;
    private PopupMenu menu;
    private AlertDialog listsDialog;
    private LinearLayout listsContent;
    private TextWatcher watcher;
    private List<Friend> renderedRows;
    private boolean rendering;
    private boolean showingRequests;
    private final Runnable sessionListener = this::onSessionChanged;

    @Override public void onCreate(@Nullable Bundle saved) {
        super.onCreate(saved);
        model = new ViewModelProvider(this, createModelFactory()).get(FriendsViewModel.class);
        model.sessionChanged();
        requests = new ViewModelProvider(this, createRequestsModelFactory()).get(FriendRequestsViewModel.class);
        if (saved != null) {
            String savedUser = saved.getString("friends_list_user");
            synchronized (Session.class) {
                if (savedUser != null && savedUser.equals(Session.getUserId(requireContext()))) {
                    model.setQuery(saved.getString("friends_query", ""));
                    model.setOnlineOnly(saved.getBoolean("friends_online", false));
                    showingRequests = saved.getBoolean("friends_requests_selected", false);
                    long selected = saved.getLong("friends_selected_list", FriendsViewModel.ALL_LISTS);
                    if (selected >= 0) model.selectList(selected);
                }
            }
        }
        Session.addChangeListener(sessionListener);
    }

    protected ViewModelProvider.Factory createModelFactory() {
        return new FriendsViewModel.Factory(requireContext());
    }

    protected ViewModelProvider.Factory createRequestsModelFactory() {
        return new FriendRequestsViewModel.Factory(requireContext());
    }

    private void onSessionChanged() {
        if (!isAdded()) return;
        if (listsDialog != null) listsDialog.dismiss();
        model.sessionChanged();
        requests.sessionChanged();
        if (getView() != null) {
            if (showingRequests) requests.ensureLoaded(); else model.ensureLoaded();
        }
    }

    @Override public void onStart() {
        super.onStart();
        model.sessionChanged();
        requests.sessionChanged();
        if (showingRequests) requests.ensureLoaded(); else model.ensureLoaded();
    }

    @Nullable @Override public View onCreateView(@NonNull LayoutInflater inflater, @Nullable ViewGroup parent,
                                                @Nullable Bundle saved) {
        return inflater.inflate(R.layout.fragment_friends, parent, false);
    }

    @Override public void onViewCreated(@NonNull View view, @Nullable Bundle saved) {
        tabs = view.findViewById(R.id.friends_tabs);
        search = view.findViewById(R.id.friends_search);
        clear = view.findViewById(R.id.friends_clear_search);
        searchRow = view.findViewById(R.id.friends_search_row);
        listSelector = view.findViewById(R.id.friends_list_selector);
        requestsMore = view.findViewById(R.id.friends_requests_more);
        empty = view.findViewById(R.id.friends_empty);
        emptyState = view.findViewById(R.id.friends_empty_state);
        loading = view.findViewById(R.id.friends_loading);
        notice = view.findViewById(R.id.friends_notice);
        cacheNotice = view.findViewById(R.id.friends_cache_notice);
        noticeRow = view.findViewById(R.id.friends_notice_row);
        refresh = view.findViewById(R.id.friends_refresh);
        list = view.findViewById(R.id.friends_list);
        list.setLayoutManager(new LinearLayoutManager(requireContext()));
        adapter = new FriendsAdapter(new FriendsAdapter.Listener() {
            @Override public void openProfile(Friend friend) { FriendsFragment.this.openProfile(friend); }
            @Override public void openChat(Friend friend) { FriendsFragment.this.openChat(friend); }
        });
        requestsAdapter = new FriendsAdapter(new FriendsAdapter.Listener() {
            @Override public void openProfile(Friend friend) {
                if (showingRequests) FriendsFragment.this.openProfile(friend);
            }
            @Override public void openChat(Friend friend) { }
            @Override public void respond(Friend friend, View anchor) { showRequestActions(friend, anchor); }
        }, false);
        list.setAdapter(showingRequests ? requestsAdapter : adapter);
        tabs.addTab(tabs.newTab().setText(R.string.friends_all));
        tabs.addTab(tabs.newTab().setText(R.string.friends_online));
        tabs.addTab(tabs.newTab().setText(R.string.friends_requests));
        tabs.addOnTabSelectedListener(new TabLayout.OnTabSelectedListener() {
            @Override public void onTabSelected(TabLayout.Tab tab) {
                if (rendering) return;
                showingRequests = tab.getPosition() == 2;
                list.setAdapter(showingRequests ? requestsAdapter : adapter);
                if (showingRequests) { hideSearchKeyboard(); requests.ensureLoaded(); renderRequests(requests.getCurrentState()); }
                else { model.setOnlineOnly(tab.getPosition() == 1); render(model.getCurrentState()); }
                list.scrollToPosition(0);
            }
            @Override public void onTabUnselected(TabLayout.Tab tab) { }
            @Override public void onTabReselected(TabLayout.Tab tab) { }
        });
        watcher = new TextWatcher() {
            @Override public void beforeTextChanged(CharSequence value, int start, int count, int after) { }
            @Override public void onTextChanged(CharSequence value, int start, int before, int count) {
                if (!rendering) { model.setQuery(value.toString()); list.scrollToPosition(0); }
            }
            @Override public void afterTextChanged(Editable value) { }
        };
        search.addTextChangedListener(watcher);
        clear.setOnClickListener(v -> model.setQuery(""));
        listSelector.setOnClickListener(v -> showListsDialog());
        refresh.setColorSchemeResources(R.color.vk_blue);
        refresh.setOnRefreshListener(() -> { if (showingRequests) requests.refresh(); else model.refresh(); });
        refresh.setOnChildScrollUpCallback((parent, child) -> list != null && list.canScrollVertically(-1));
        view.findViewById(R.id.friends_retry).setOnClickListener(v -> { if (showingRequests) requests.retry(); else model.retry(); });
        requestsMore.setOnClickListener(v -> requests.loadMore());
        model.state().observe(getViewLifecycleOwner(), this::render);
        requests.state().observe(getViewLifecycleOwner(), this::renderRequests);
        model.ensureLoaded();
        if (showingRequests) requests.ensureLoaded();
    }

    private void render(FriendsViewModel.State state) {
        if (adapter == null) return;
        rendering = true;
        if (listsDialog != null && listsDialog.isShowing()) renderLists(state);
        tabs.getTabAt(0).setText(state.loaded ? getString(R.string.friends_all_count, state.totalCount) : getString(R.string.friends_all));
        tabs.getTabAt(1).setText(state.fromCache ? getString(R.string.friends_online_unavailable)
                : state.loaded ? getString(R.string.friends_online_count, state.onlineCount) : getString(R.string.friends_online));
        tabs.selectTab(tabs.getTabAt(showingRequests ? 2 : state.onlineOnly ? 1 : 0));
        if (showingRequests) { rendering = false; return; }
        searchRow.setVisibility(View.VISIBLE);
        listSelector.setVisibility(View.VISIBLE);
        listSelector.setText(getString(R.string.friends_lists_select, selectedListName(state)));
        requestsMore.setVisibility(View.GONE);
        cacheNotice.setVisibility(state.fromCache ? View.VISIBLE : View.GONE);
        if (state.fromCache) {
            String timestamp = java.text.DateFormat.getDateTimeInstance(java.text.DateFormat.SHORT,
                    java.text.DateFormat.SHORT).format(new java.util.Date(state.cacheTime));
            cacheNotice.setText(getString(R.string.friends_cache_notice, timestamp));
        }
        adapter.setCached(state.fromCache);
        if (!search.getText().toString().equals(state.query)) {
            search.setText(state.query);
            search.setSelection(search.length());
        }
        clear.setVisibility(state.query.isEmpty() ? View.INVISIBLE : View.VISIBLE);
        if (!state.visibleItems.equals(renderedRows)) {
            renderedRows = state.visibleItems;
            adapter.submit(state.visibleItems);
        }
        refresh.setRefreshing(state.refreshing);
        emptyState.setVisibility(state.visibleItems.isEmpty() ? View.VISIBLE : View.GONE);
        loading.setVisibility(state.loading && !state.loaded ? View.VISIBLE : View.GONE);
        empty.setText(state.loading && !state.loaded ? R.string.friends_loading
                : state.error != null && !state.loaded ? R.string.friends_load_failed
                : !state.query.trim().isEmpty() ? R.string.friends_not_found
                : state.onlineOnly ? R.string.friends_no_online
                : state.selectedListId != FriendsViewModel.ALL_LISTS ? R.string.friends_lists_no_friends : R.string.friends_empty);
        noticeRow.setVisibility(state.error == null ? View.GONE : View.VISIBLE);
        if (state.error != null) notice.setText(errorText(state.error));
        rendering = false;
    }

    private void renderRequests(FriendRequestsViewModel.State state) {
        if (requestsAdapter == null || state == null) return;
        tabs.getTabAt(2).setText(state.loaded ? getString(R.string.friends_requests_count, state.total) : getString(R.string.friends_requests));
        if (!showingRequests) return;
        rendering = true;
        tabs.selectTab(tabs.getTabAt(2));
        searchRow.setVisibility(View.GONE);
        listSelector.setVisibility(View.GONE);
        cacheNotice.setVisibility(View.GONE);
        requestsAdapter.setRequestsEnabled(!state.loading && !state.actionInFlight);
        requestsAdapter.submit(state.items);
        refresh.setRefreshing(state.refreshing);
        emptyState.setVisibility(state.items.isEmpty() ? View.VISIBLE : View.GONE);
        loading.setVisibility(state.loading && !state.loaded ? View.VISIBLE : View.GONE);
        empty.setText(state.loading && !state.loaded ? R.string.friends_loading
                : state.error != null && !state.loaded ? R.string.friends_load_failed
                : state.total > 0 ? R.string.friends_requests_no_profiles : R.string.friends_requests_empty);
        noticeRow.setVisibility(state.error == null ? View.GONE : View.VISIBLE);
        if (state.error != null) notice.setText(errorText(state.error));
        requestsMore.setVisibility(state.hasMore && !state.loading && !state.actionInFlight && state.error == null ? View.VISIBLE : View.GONE);
        rendering = false;
    }

    private boolean requestRowIsCurrent(Friend friend) {
        FriendRequestsViewModel.State current = requests.getCurrentState();
        return isAdded() && showingRequests && requests.isCurrentSession() && current != null
                && !current.loading && !current.actionInFlight && current.items.contains(friend);
    }

    private void showRequestActions(Friend friend, View anchor) {
        if (!requestRowIsCurrent(friend)) return;
        PopupMenu actions = new PopupMenu(requireContext(), anchor);
        actions.getMenu().add(0, 1, 0, R.string.friends_request_accept);
        actions.getMenu().add(0, 2, 1, R.string.friends_request_decline);
        actions.setOnMenuItemClickListener(item -> {
            if (!requestRowIsCurrent(friend)) return true;
            confirmRequest(friend, item.getItemId() == 1);
            return true;
        });
        actions.show();
    }

    void confirmRequest(Friend friend, boolean accept) {
        if (!requestRowIsCurrent(friend)) return;
        new androidx.appcompat.app.AlertDialog.Builder(requireContext())
                .setMessage(getString(accept ? R.string.friends_request_accept_confirm : R.string.friends_request_decline_confirm, friend.name))
                .setNegativeButton(android.R.string.cancel, null)
                .setPositiveButton(accept ? R.string.friends_request_accept : R.string.friends_request_decline,
                        (dialog, which) -> { if (requestRowIsCurrent(friend)) requests.respond(friend, accept); })
                .show();
    }

    private static int errorText(FriendsError error) {
        switch (error.kind) {
            case AUTH: return R.string.friends_error_auth;
            case ACCESS: return R.string.friends_error_access;
            case RATE_LIMITED: return R.string.friends_error_rate;
            case NETWORK: return R.string.friends_error_network;
            default: return R.string.friends_error_generic;
        }
    }

    private String selectedListName(FriendsViewModel.State state) {
        if (state.selectedListId == FriendsViewModel.ALL_LISTS) return getString(R.string.friends_lists_all);
        for (FriendList folder : state.lists) if (folder.id == state.selectedListId) return folder.name;
        return getString(R.string.friends_lists_unknown, state.selectedListId);
    }

    private void showListsDialog() {
        if (showingRequests || !model.isCurrentSession()) { onSessionChanged(); return; }
        if (listsDialog != null) listsDialog.dismiss();
        ScrollView scroll = new ScrollView(requireContext());
        listsContent = new LinearLayout(requireContext());
        listsContent.setOrientation(LinearLayout.VERTICAL);
        scroll.addView(listsContent);
        AlertDialog dialog = new AlertDialog.Builder(requireContext()).setTitle(R.string.friends_lists_title)
                .setView(scroll).setNegativeButton(android.R.string.cancel, null).create();
        listsDialog = dialog;
        dialog.setOnDismissListener(closed -> {
            if (listsDialog == closed) {
                listsDialog = null;
                listsContent = null;
                model.cancelLists();
            }
        });
        dialog.show();
        renderLists(model.getCurrentState());
        model.ensureListsLoaded();
    }

    private void renderLists(FriendsViewModel.State state) {
        if (listsContent == null || state == null) return;
        listsContent.removeAllViews();
        addListOption(getString(R.string.friends_lists_all), state.selectedListId == FriendsViewModel.ALL_LISTS,
                () -> chooseList(FriendsViewModel.ALL_LISTS));
        for (FriendList folder : state.lists) {
            addListOption(folder.name, state.selectedListId == folder.id, () -> chooseList(folder.id));
        }
        if (state.listsLoading) addListMessage(getString(R.string.friends_lists_loading), false, null);
        else if (state.listsError != null) {
            addListMessage(getString(listErrorText(state.listsError)), false, null);
            addListMessage(getString(R.string.friends_retry), true, () -> model.retryLists());
        } else if (state.listsLoaded && state.lists.isEmpty()) {
            addListMessage(getString(R.string.friends_lists_empty), false, null);
        }
        if (state.listsLoaded && !state.listsLoading && state.listsError == null) {
            addListMessage(getString(R.string.friends_lists_refresh), true, () -> model.refreshLists());
        }
    }

    private void addListOption(String title, boolean selected, Runnable action) {
        addListMessage((selected ? "✓  " : "") + title, true, action);
    }

    private void addListMessage(String title, boolean clickable, @Nullable Runnable action) {
        TextView row = new TextView(requireContext());
        row.setText(title);
        row.setTextSize(16);
        float density = getResources().getDisplayMetrics().density;
        row.setMinHeight((int) (48 * density + .5f));
        row.setGravity(android.view.Gravity.CENTER_VERTICAL);
        row.setPadding((int) (24 * density), 0, (int) (24 * density), 0);
        if (clickable && action != null) {
            android.util.TypedValue ripple = new android.util.TypedValue();
            if (requireContext().getTheme().resolveAttribute(androidx.appcompat.R.attr.selectableItemBackground, ripple, true)
                    && ripple.resourceId != 0) row.setBackgroundResource(ripple.resourceId);
            row.setOnClickListener(v -> action.run());
        }
        listsContent.addView(row);
    }

    private void chooseList(long id) {
        if (!model.isCurrentSession()) { onSessionChanged(); return; }
        if (id != FriendsViewModel.ALL_LISTS) {
            boolean present = false;
            for (FriendList folder : model.getCurrentState().lists) if (folder.id == id) { present = true; break; }
            if (!present) return;
        }
        model.selectList(id);
        list.scrollToPosition(0);
        if (listsDialog != null) listsDialog.dismiss();
    }

    private static int listErrorText(FriendsError error) {
        switch (error.kind) {
            case AUTH: return R.string.friends_lists_error_auth;
            case ACCESS: return R.string.friends_lists_error_access;
            case RATE_LIMITED: return R.string.friends_lists_error_rate;
            case NETWORK: return R.string.friends_lists_error_network;
            default: return R.string.friends_lists_error_generic;
        }
    }

    public void showFriendsSearch() {
        if (search == null) return;
        if (showingRequests && tabs != null) tabs.selectTab(tabs.getTabAt(0));
        EditText target = search;
        target.requestFocus();
        target.post(() -> {
            if (search == target && target.getWindowToken() != null) {
                InputMethodManager keyboard = (InputMethodManager) target.getContext().getSystemService(Context.INPUT_METHOD_SERVICE);
                if (keyboard != null) keyboard.showSoftInput(target, InputMethodManager.SHOW_IMPLICIT);
            }
        });
    }

    public void showFriendsMenu(View anchor) {
        if (adapter == null) return;
        if (menu != null) menu.dismiss();
        menu = new PopupMenu(requireContext(), anchor);
        FriendsViewModel.State state = model.getCurrentState();
        menu.getMenu().add(0, 1, 0, R.string.friends_all).setCheckable(true).setChecked(!showingRequests && !state.onlineOnly);
        menu.getMenu().add(0, 2, 1, R.string.friends_online).setCheckable(true)
                .setChecked(!showingRequests && state.onlineOnly).setEnabled(!state.fromCache);
        menu.getMenu().add(0, 4, 2, R.string.friends_requests).setCheckable(true).setChecked(showingRequests);
        menu.getMenu().add(1, 3, 3, R.string.friends_refresh)
                .setEnabled(showingRequests ? !requests.getCurrentState().loading : !state.loading);
        menu.setOnMenuItemClickListener(item -> {
            if (item.getItemId() == 3) { if (showingRequests) requests.refresh(); else model.refresh(); }
            else tabs.selectTab(tabs.getTabAt(item.getItemId() == 4 ? 2 : item.getItemId() == 2 ? 1 : 0));
            return true;
        });
        menu.show();
    }

    protected void openProfile(Friend friend) {
        if (showingRequests && !requests.isCurrentSession()) { onSessionChanged(); return; }
        // A delayed click from a recycled holder must not navigate using a previous snapshot.
        if (showingRequests && !requests.getCurrentState().items.contains(friend)) return;
        if (!showingRequests && !model.isCurrentSession()) { onSessionChanged(); return; }
        if (!showingRequests && !model.getCurrentState().items.contains(friend)) return;
        hideSearchKeyboard();
        navigateToProfile(friend);
    }

    protected void navigateToProfile(Friend friend) {
        if (getActivity() instanceof MainActivity) {
            ((MainActivity) getActivity()).openFragment(ProfileFragment.newInstance(friend.id), R.string.profile_title);
        }
    }

    protected void openChat(Friend friend) {
        if (showingRequests || !model.isCurrentSession()) { onSessionChanged(); return; }
        if (!model.getCurrentState().items.contains(friend)) return;
        hideSearchKeyboard();
        Intent intent = new Intent(requireContext(), ChatActivity.class);
        intent.putExtra(ChatActivity.EXTRA_PEER_ID, friend.id);
        intent.putExtra(ChatActivity.EXTRA_TITLE, friend.name);
        intent.putExtra(ChatActivity.EXTRA_PHOTO, friend.photo);
        startActivity(intent);
    }

    private void hideSearchKeyboard() {
        if (search == null) return;
        InputMethodManager keyboard = (InputMethodManager) search.getContext().getSystemService(Context.INPUT_METHOD_SERVICE);
        if (keyboard != null) keyboard.hideSoftInputFromWindow(search.getWindowToken(), 0);
        search.clearFocus();
    }

    @Override public void onSaveInstanceState(@NonNull Bundle state) {
        synchronized (Session.class) {
            if (model.isCurrentSession()) {
                state.putString("friends_query", model.getCurrentState().query);
                state.putBoolean("friends_online", model.getCurrentState().onlineOnly);
                state.putBoolean("friends_requests_selected", showingRequests);
                state.putLong("friends_selected_list", model.getCurrentState().selectedListId);
                state.putString("friends_list_user", Session.getUserId(requireContext()));
            }
        }
        super.onSaveInstanceState(state);
    }

    @Override public void onDestroyView() {
        if (menu != null) menu.dismiss();
        if (listsDialog != null) listsDialog.dismiss();
        menu = null;
        search.removeTextChangedListener(watcher);
        list.setAdapter(null);
        adapter = null;
        requestsAdapter = null;
        renderedRows = null;
        watcher = null;
        tabs = null;
        search = null;
        clear = emptyState = loading = noticeRow = searchRow = requestsMore = null;
        empty = notice = cacheNotice = listSelector = null;
        list = null;
        refresh = null;
        super.onDestroyView();
    }

    @Override public void onDestroy() {
        Session.removeChangeListener(sessionListener);
        super.onDestroy();
    }
}
