package com.vktea.notifications;

import android.content.Intent;
import android.os.Bundle;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.TextView;
import android.widget.Toast;
import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.appcompat.widget.PopupMenu;
import androidx.appcompat.app.AlertDialog;
import androidx.fragment.app.Fragment;
import androidx.lifecycle.ViewModelProvider;
import androidx.recyclerview.widget.LinearLayoutManager;
import androidx.recyclerview.widget.RecyclerView;
import androidx.swiperefreshlayout.widget.SwipeRefreshLayout;
import com.vktea.R;
import com.vktea.auth.Session;

public class NotificationsFragment extends Fragment {
    private NotificationsViewModel model;
    private NotificationsAdapter adapter;
    private RecyclerView list;
    private SwipeRefreshLayout refresh;
    private View emptyState, loading, noticeRow, more;
    private TextView empty, notice;
    private PopupMenu menu;
    private AlertDialog filterDialog;
    private AlertDialog markDialog;

    @Override public void onCreate(@Nullable Bundle saved) {
        super.onCreate(saved);
        model = new ViewModelProvider(this, createModelFactory()).get(NotificationsViewModel.class);
    }
    protected ViewModelProvider.Factory createModelFactory() { return new NotificationsViewModel.Factory(requireContext()); }
    @Nullable @Override public View onCreateView(@NonNull LayoutInflater inflater, @Nullable ViewGroup parent, @Nullable Bundle saved) {
        return inflater.inflate(R.layout.fragment_notifications, parent, false);
    }
    @Override public void onViewCreated(@NonNull View view, @Nullable Bundle saved) {
        if (com.vktea.ui.AppearanceSettings.isStyleB(requireContext()))
            view.setBackgroundColor(com.vktea.ui.TeaColors.get(requireContext(), R.color.page_background));

        emptyState = view.findViewById(R.id.notifications_empty_state);
        empty = view.findViewById(R.id.notifications_empty);
        loading = view.findViewById(R.id.notifications_loading);
        noticeRow = view.findViewById(R.id.notifications_notice_row);
        notice = view.findViewById(R.id.notifications_notice);
        more = view.findViewById(R.id.notifications_more);
        refresh = view.findViewById(R.id.notifications_refresh);
        list = view.findViewById(R.id.notifications_list);
        LinearLayoutManager layout = new LinearLayoutManager(requireContext());
        list.setLayoutManager(layout);
        adapter = new NotificationsAdapter(this::openEvent);
        list.setAdapter(adapter);
        com.vktea.util.RecyclerSteady.steady(list);
        list.addOnScrollListener(new RecyclerView.OnScrollListener() {
            @Override public void onScrolled(@NonNull RecyclerView recycler, int dx, int dy) {
                if (dy > 0 && layout.findLastVisibleItemPosition() >= adapter.getItemCount() - 4) model.loadMore();
            }
        });
        refresh.setColorSchemeColors(com.vktea.ui.TeaColors.get(refresh.getContext(), R.color.vk_blue));
        refresh.setOnRefreshListener(() -> {
            if (model.getCurrentState().loading) refresh.setRefreshing(model.getCurrentState().refreshing);
            else model.refresh();
        });
        refresh.setOnChildScrollUpCallback((parent, child) -> list != null && list.canScrollVertically(-1));
        view.findViewById(R.id.notifications_retry).setOnClickListener(v -> model.retry());
        more.setOnClickListener(v -> model.loadMore());
        model.synchronizeSession();
        model.state().observe(getViewLifecycleOwner(), this::render);
        model.markEvents().observe(getViewLifecycleOwner(), event -> {
            if (event == null || !event.consume() || !isAdded() || event.session != Session.generation()) return;
            if (event.error != null) {
                Toast.makeText(requireContext(), R.string.notifications_mark_unconfirmed, Toast.LENGTH_LONG).show();
            } else if (getActivity() instanceof com.vktea.MainActivity) {
                ((com.vktea.MainActivity) getActivity()).refreshNotificationCounters(event.session);
            } else {
                Toast.makeText(requireContext(), R.string.notifications_mark_success, Toast.LENGTH_SHORT).show();
            }
        });
        model.ensureLoaded();
    }
    @Override public void onStart() {
        super.onStart();
        model.synchronizeSession();
        String token = Session.getToken(requireContext());
        if (Session.isAuthorized(requireContext()) && token != null && !token.isEmpty()) model.ensureLoaded();
    }
    private void render(NotificationsViewModel.State state) {
        if (adapter == null) return;
        adapter.submit(state.items);
        refresh.setRefreshing(state.refreshing);
        emptyState.setVisibility(state.items.isEmpty() ? View.VISIBLE : View.GONE);
        loading.setVisibility(state.loading && !state.loaded ? View.VISIBLE : View.GONE);
        empty.setText(state.loading && !state.loaded ? R.string.notifications_loading
                : state.error != null && !state.loaded ? R.string.notifications_load_failed : R.string.notifications_empty);
        noticeRow.setVisibility(state.error == null ? View.GONE : View.VISIBLE);
        if (state.error != null) notice.setText(errorText(state.error));
        more.setVisibility(state.loaded && !state.nextFrom.isEmpty() ? View.VISIBLE : View.GONE);
        more.setEnabled(!state.loading && state.error == null);
        ((TextView) more).setText(state.loadingMore ? R.string.notifications_loading_more : R.string.notifications_more);
    }
    private static int errorText(NotificationsError error) {
        switch (error.kind) {
            case AUTH: return R.string.notifications_error_auth;
            case ACCESS: return R.string.notifications_error_access;
            case RATE_LIMITED: return R.string.notifications_error_rate;
            case NETWORK: return R.string.notifications_error_network;
            default: return R.string.notifications_error_generic;
        }
    }
    public void showNotificationsMenu(View anchor) {
        if (!isAdded() || getView() == null) return;
        if (menu != null) menu.dismiss();
        menu = new PopupMenu(requireContext(), anchor);
        menu.getMenu().add(0, 1, 0, R.string.notifications_refresh).setEnabled(!model.getCurrentState().loading);
        String selection = model.getCurrentState().filters;
        menu.getMenu().add(0, 2, 1, selection.isEmpty() ? getString(R.string.notifications_filters)
                : getString(R.string.notifications_filters_selected, selection.split(",").length));
        menu.getMenu().add(0, 3, 2, R.string.notifications_mark_all)
                .setEnabled(!model.getCurrentState().markingViewed);
        menu.setOnMenuItemClickListener(item -> {
            if (item.getItemId() == 1) model.refresh();
            else if (item.getItemId() == 2) showFilterDialog();
            else if (item.getItemId() == 3) showMarkViewedDialog();
            return true;
        });
        menu.show();
    }

    void showMarkViewedDialog() {
        if (!isAdded() || getView() == null) return;
        model.synchronizeSession();
        final long session = Session.generation();
        if (markDialog != null) markDialog.dismiss();
        markDialog = new AlertDialog.Builder(requireContext())
                .setTitle(R.string.notifications_mark_all)
                .setMessage(R.string.notifications_mark_confirm)
                .setNegativeButton(android.R.string.cancel, null)
                .setPositiveButton(R.string.notifications_mark_action, (dialog, which) -> {
                    if (!isAdded() || getView() == null || !model.markViewed(session)) {
                        if (isAdded()) Toast.makeText(requireContext(), R.string.notifications_mark_unconfirmed, Toast.LENGTH_LONG).show();
                    }
                }).show();
    }
    void showFilterDialog() {
        if (!isAdded() || getView() == null) return;
        if (filterDialog != null) filterDialog.dismiss();
        model.synchronizeSession();
        final long session = Session.generation();
        String value = model.getCurrentState().filters;
        boolean[] checked = new boolean[NotificationFilters.KEYS.length + 1];
        java.util.Set<String> selected = new java.util.HashSet<>(java.util.Arrays.asList(value.split(",")));
        checked[0] = value.isEmpty();
        for (int i = 0; i < NotificationFilters.KEYS.length; i++) checked[i + 1] = selected.contains(NotificationFilters.KEYS[i]);
        filterDialog = new AlertDialog.Builder(requireContext())
                .setTitle(R.string.notifications_filters)
                .setMultiChoiceItems(R.array.notifications_filter_labels, checked, (dialog, which, isChecked) -> {
                    checked[which] = isChecked;
                    if (which == 0 && isChecked) {
                        for (int i = 1; i < checked.length; i++) {
                            checked[i] = false;
                            ((AlertDialog) dialog).getListView().setItemChecked(i, false);
                        }
                    } else if (which > 0 && isChecked && checked[0]) {
                        checked[0] = false;
                        ((AlertDialog) dialog).getListView().setItemChecked(0, false);
                    }
                })
                .setNegativeButton(android.R.string.cancel, null)
                .setPositiveButton(R.string.notifications_filter_apply, null)
                .create();
        AlertDialog shown = filterDialog;
        shown.setOnShowListener(ignored -> shown.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener(v -> {
            if (!isAdded() || getView() == null || session != Session.generation()) {
                shown.dismiss();
                return;
            }
            StringBuilder selection = new StringBuilder();
            int count = 0;
            for (int i = 0; i < NotificationFilters.KEYS.length; i++) if (checked[i + 1]) {
                if (count++ > 0) selection.append(',');
                selection.append(NotificationFilters.KEYS[i]);
            }
            if (!checked[0] && count == 0) {
                Toast.makeText(requireContext(), R.string.notifications_filter_choose_one, Toast.LENGTH_SHORT).show();
                return;
            }
            model.setFilters(checked[0] ? "" : selection.toString(), session);
            shown.dismiss();
        }));
        shown.show();
    }
    protected void openEvent(NotificationEvent event) {
        if (!isAdded() || event == null) return;
        NotificationTarget target = NotificationTarget.parse(event.url);
        if (target == null) {
            android.widget.Toast.makeText(requireContext(), R.string.notifications_target_unavailable, android.widget.Toast.LENGTH_SHORT).show();
            return;
        }
        String accessKey = target.accessKey.isEmpty()
                ? NotificationTarget.safeAccessKey(event.accessKey) : target.accessKey;
        switch (target.kind) {
            case POST:
                com.vktea.feed.PostActivity.startById(requireContext(), target.ownerId, target.itemId,
                        target.commentId > 0 ? target.commentId : event.commentId);
                return;
            case PHOTO:
                com.vktea.feed.PhotoDiscussionActivity.start(requireContext(),
                        new com.vktea.feed.ViewerPhoto("", target.itemId, target.ownerId, accessKey,
                                0, 0, 0, false, false, false, false), event.commentId);
                return;
            case VIDEO:
                // The native player has no video comments; preserve the discussion link in-app.
                if (event.type != null && event.type.contains("comment")) break;
                Intent video = new Intent(requireContext(), com.vktea.feed.VideoPlayerActivity.class)
                        .putExtra("owner_id", target.ownerId).putExtra("video_id", target.itemId);
                if (!accessKey.isEmpty()) video.putExtra("access_key", accessKey);
                startActivity(video);
                return;
            case PROFILE:
                if (getActivity() instanceof com.vktea.MainActivity) {
                    ((com.vktea.MainActivity) getActivity()).openFragment(
                            com.vktea.feed.ProfileFragment.newInstance(target.ownerId), R.string.profile_title);
                } else {
                    startActivity(new Intent(requireContext(), com.vktea.MainActivity.class)
                            .putExtra(com.vktea.MainActivity.EXTRA_OPEN_PROFILE, target.ownerId));
                }
                return;
            default:
                break;
        }
        startActivity(new Intent(requireContext(), com.vktea.auth.AuthWebViewActivity.class)
                .setData(android.net.Uri.parse(target.url.toString())));
    }
    @Override public void onDestroyView() {
        if (menu != null) menu.dismiss();
        if (filterDialog != null) filterDialog.dismiss();
        if (markDialog != null) markDialog.dismiss();
        markDialog = null;
        filterDialog = null;
        menu = null;
        if (list != null) list.setAdapter(null);
        list = null; adapter = null; refresh = null; empty = notice = null;
        emptyState = loading = noticeRow = more = null;
        super.onDestroyView();
    }
}
