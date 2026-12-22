package com.vktea.fave;

import android.content.Intent;
import android.os.Bundle;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.ImageView;
import android.widget.ImageButton;
import android.widget.PopupMenu;
import android.widget.TextView;
import android.widget.Toast;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.appcompat.app.AlertDialog;
import androidx.fragment.app.Fragment;
import androidx.recyclerview.widget.LinearLayoutManager;
import androidx.recyclerview.widget.RecyclerView;
import androidx.swiperefreshlayout.widget.SwipeRefreshLayout;

import com.bumptech.glide.Glide;
import com.vktea.MainActivity;
import com.vktea.R;
import com.vktea.api.VKApi;
import com.vktea.auth.Session;
import com.vktea.feed.PostActivity;
import com.vktea.feed.PostPhotosRenderer;
import com.vktea.feed.VideoPlayerActivity;

import org.json.JSONObject;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/** Закладки: единый fave.get; открытие постов/фото/видео нативными экранами. */
public class FaveFragment extends Fragment {

    private static final int PAGE_SIZE = 30;

    private RecyclerView list;
    private SwipeRefreshLayout refresh;
    private View stateView, loadingView, retry;
    private TextView stateText;
    private final List<FaveModels.FaveEntry> entries = new ArrayList<>();
    private boolean loadingData;
    private int nextOffset;
    private boolean hasMore = true;
    private int requestGeneration;
    private long sessionGeneration;
    private boolean removalPending;
    private int removalGeneration;
    private final Runnable sessionChange = this::syncSession;

    @Nullable @Override
    public View onCreateView(@NonNull LayoutInflater inflater, @Nullable ViewGroup parent,
                             @Nullable Bundle savedInstanceState) {
        return inflater.inflate(R.layout.fragment_fave, parent, false);
    }

    @Override public void onViewCreated(@NonNull View view, @Nullable Bundle savedInstanceState) {
        sessionGeneration = Session.generation();
        entries.clear();
        list = view.findViewById(R.id.fave_list);
        refresh = view.findViewById(R.id.fave_refresh);
        stateView = view.findViewById(R.id.fave_state);
        stateText = view.findViewById(R.id.fave_state_text);
        if (com.vktea.ui.AppearanceSettings.isStyleB(requireContext()))
            stateText.setTextColor(com.vktea.ui.TeaColors.get(requireContext(), R.color.post_time));

        loadingView = view.findViewById(R.id.fave_loading);
        retry = view.findViewById(R.id.fave_retry);
        LinearLayoutManager layout = new LinearLayoutManager(requireContext());
        list.setLayoutManager(layout);
        list.setAdapter(new Adapter());
        com.vktea.util.RecyclerSteady.steady(list);
        list.addOnScrollListener(new RecyclerView.OnScrollListener() {
            @Override public void onScrolled(@NonNull RecyclerView recyclerView, int dx, int dy) {
                if (dy <= 0) return;
                if (layout.findLastVisibleItemPosition() >= entries.size() - 4
                        && hasMore && !loadingData) load(false);
            }
        });
        refresh.setOnRefreshListener(this::reload);
        retry.setOnClickListener(v -> reload());
        reload();
    }

    private void reload() {
        ++requestGeneration;
        loadingData = false;
        nextOffset = 0;
        hasMore = true;
        load(true);
    }

    private void load(boolean restart) {
        if (loadingData || !Session.isAuthorized(requireContext())) return;
        loadingData = true;
        final int generation = ++requestGeneration;
        if (restart) loadingView.setVisibility(entries.isEmpty() ? View.VISIBLE : View.GONE);
        request("fave.get",
                "count=" + PAGE_SIZE + "&offset=" + nextOffset
                        + "&fields=first_name,last_name,photo_100,name",
                new VKApi.Callback() {
                    @Override public void success(JSONObject response) {
                        if (generation != requestGeneration || !isAdded() || getView() == null) return;
                        Map<Long, String> names = new HashMap<>();
                        List<FaveModels.FaveEntry> page = FaveModels.parse(response, names);
                        JSONObject data = response == null ? null : response.optJSONObject("response");
                        int total = data == null ? 0 : data.optInt("count", 0);
                        requireActivity().runOnUiThread(() -> {
                            if (generation != requestGeneration || !isAdded() || getView() == null) return;
                            loadingData = false;
                            loadingView.setVisibility(View.GONE);
                            refresh.setRefreshing(false);
                            if (nextOffset == 0) clearEntries();
                            int start = entries.size();
                            entries.addAll(page);
                            nextOffset += page.size();
                            hasMore = !page.isEmpty() && (total <= 0 || nextOffset < total);
                            if (!page.isEmpty()) list.getAdapter().notifyItemRangeInserted(start, page.size());
                            if (entries.isEmpty()) {
                                stateText.setText(R.string.fave_empty);
                                stateView.setVisibility(View.VISIBLE);
                            } else {
                                stateView.setVisibility(View.GONE);
                            }
                        });
                    }

                    @Override public void error(Exception e) {
                        if (generation != requestGeneration || !isAdded() || getView() == null) return;
                        requireActivity().runOnUiThread(() -> {
                            if (generation != requestGeneration || !isAdded() || getView() == null) return;
                            loadingData = false;
                            loadingView.setVisibility(View.GONE);
                            refresh.setRefreshing(false);
                            if (entries.isEmpty()) {
                                stateText.setText(R.string.fave_load_failed);
                                retry.setVisibility(View.VISIBLE);
                                stateView.setVisibility(View.VISIBLE);
                            } else {
                                Toast.makeText(requireContext(), R.string.fave_load_failed,
                                        Toast.LENGTH_SHORT).show();
                            }
                        });
                    }
                });
    }

    protected void request(String method, String params, VKApi.Callback callback) {
        VKApi.get(requireContext(), method, params, callback);
    }

    protected void removeRequest(String method, String params, VKApi.Callback callback) {
        VKApi.mutate(requireContext(), method, params, callback, "5.131");
    }

    @Override public void onStart() {
        super.onStart();
        Session.addChangeListener(sessionChange);
        syncSession();
    }

    @Override public void onStop() {
        Session.removeChangeListener(sessionChange);
        super.onStop();
    }

    @Override public void onDestroyView() {
        ++requestGeneration;
        loadingData = false;
        removalPending = false;
        ++removalGeneration;
        super.onDestroyView();
    }

    private void syncSession() {
        if (!isAdded() || getView() == null || sessionGeneration == Session.generation()) return;
        sessionGeneration = Session.generation();
        ++requestGeneration;
        loadingData = false;
        removalPending = false;
        ++removalGeneration;
        clearEntries();
        loadingView.setVisibility(View.GONE);
        refresh.setRefreshing(false);
        stateView.setVisibility(View.GONE);
        if (Session.isAuthorized(requireContext())) reload();
    }

    private void clearEntries() {
        int oldCount = entries.size();
        entries.clear();
        if (oldCount > 0) list.getAdapter().notifyItemRangeRemoved(0, oldCount);
    }

    private void open(FaveModels.FaveEntry entry) {
        if (sessionGeneration != Session.generation()) return;
        switch (entry.kind) {
            case POST:
                if (entry.ownerId != 0 && entry.itemId != 0) {
                    PostActivity.startById(requireContext(), entry.ownerId, entry.itemId);
                }
                break;
            case PHOTO: {
                ArrayList<String> urls = new ArrayList<>();
                urls.add(entry.previewUrl);
                PostPhotosRenderer.openViewer(requireContext(), urls,
                        new ArrayList<>(), 0);
                break;
            }
            case VIDEO:
                if (entry.ownerId != 0 && entry.itemId != 0) {
                    startActivity(new Intent(requireContext(), VideoPlayerActivity.class)
                            .putExtra("owner_id", entry.ownerId)
                            .putExtra("video_id", entry.itemId));
                }
                break;
            case LINK:
            case ARTICLE:
                if (!entry.subtitle.isEmpty()) {
                    try {
                        startActivity(new Intent(requireContext(), com.vktea.auth.AuthWebViewActivity.class)
                                .setData(android.net.Uri.parse(entry.subtitle)));
                    } catch (Exception ignored) {
                        Toast.makeText(requireContext(), R.string.chat_attachment_open_failed,
                                Toast.LENGTH_SHORT).show();
                    }
                }
                break;
            case USER:
            case GROUP:
                if (entry.kind == FaveModels.Kind.USER) {
                    startActivity(new Intent(requireContext(), MainActivity.class)
                            .putExtra(MainActivity.EXTRA_OPEN_PROFILE, entry.ownerId));
                }
                break;
            default:
                break;
        }
    }

    private void showActions(View anchor, FaveModels.FaveEntry entry) {
        if (!canAct(entry) || FaveRemoval.forEntry(entry) == null) return;
        PopupMenu menu = new PopupMenu(requireContext(), anchor);
        menu.getMenu().add(0, 1, 0, R.string.fave_remove).setOnMenuItemClickListener(item -> {
            if (!canAct(entry)) return true;
            final long generation = sessionGeneration;
            new AlertDialog.Builder(requireContext())
                    .setMessage(R.string.fave_remove_confirm)
                    .setNegativeButton(android.R.string.cancel, null)
                    .setPositiveButton(R.string.fave_remove, (dialog, which) -> {
                        if (generation == Session.generation() && canAct(entry)) remove(entry, generation);
                    }).show();
            return true;
        });
        menu.show();
    }

    private boolean canAct(FaveModels.FaveEntry entry) {
        return isAdded() && getView() != null && sessionGeneration == Session.generation()
                && !removalPending && entries.contains(entry) && Session.isAuthorized(requireContext());
    }

    private void remove(FaveModels.FaveEntry entry, long generation) {
        FaveRemoval action = FaveRemoval.forEntry(entry);
        if (action == null || !canAct(entry)) return;
        removalPending = true;
        final int mutation = ++removalGeneration;
        removeRequest(action.method, action.params, new VKApi.Callback() {
            @Override public void success(JSONObject response) {
                Object value = response == null ? null : response.opt("response");
                finishRemoval(entry, generation, mutation, Boolean.TRUE.equals(value)
                        || value instanceof Number && ((Number) value).intValue() == 1);
            }
            @Override public void error(Exception error) { finishRemoval(entry, generation, mutation, false); }
        });
    }

    private void finishRemoval(FaveModels.FaveEntry entry, long generation, int mutation, boolean success) {
        if (!isAdded()) return;
        requireActivity().runOnUiThread(() -> {
            if (!isAdded() || getView() == null || sessionGeneration != generation
                    || Session.generation() != generation || !removalPending || removalGeneration != mutation) return;
            removalPending = false;
            Toast.makeText(requireContext(), success ? R.string.fave_remove_done : R.string.fave_remove_failed,
                    Toast.LENGTH_SHORT).show();
            if (success) {
                int position = entries.indexOf(entry);
                if (position >= 0) {
                    entries.remove(position);
                    list.getAdapter().notifyItemRemoved(position);
                }
                // Refresh after server confirmation so pagination remains consistent.
                reload();
            }
        });
    }

    private final class Adapter extends RecyclerView.Adapter<Adapter.Holder> {
        @NonNull @Override public Holder onCreateViewHolder(@NonNull ViewGroup parent, int viewType) {
            View item = LayoutInflater.from(parent.getContext()).inflate(R.layout.item_fave_row, parent, false);
            if (com.vktea.ui.AppearanceSettings.isStyleB(parent.getContext())) {
                com.vktea.ui.StyleBCards.card(item, true, 12, 4);
                ((TextView) item.findViewById(R.id.fave_title)).setTextColor(
                        com.vktea.ui.TeaColors.get(parent.getContext(), R.color.almost_black));
                ((TextView) item.findViewById(R.id.fave_subtitle)).setTextColor(
                        com.vktea.ui.TeaColors.get(parent.getContext(), R.color.post_time));
            }
            return new Holder(item);
        }

        @Override public void onBindViewHolder(@NonNull Holder holder, int position) {
            FaveModels.FaveEntry entry = entries.get(position);
            holder.title.setText(entry.title);
            holder.subtitle.setText(entry.subtitle);
            if (entry.previewUrl.isEmpty()) {
                holder.preview.setImageResource(typeIcon(entry.kind));
            } else {
                Glide.with(holder.preview).load(entry.previewUrl).centerCrop().into(holder.preview);
            }
            holder.itemView.setOnClickListener(v -> open(entry));
            boolean removable = FaveRemoval.forEntry(entry) != null;
            holder.more.setVisibility(removable ? View.VISIBLE : View.INVISIBLE);
            holder.more.setOnClickListener(removable ? v -> showActions(v, entry) : null);
        }

        @Override public int getItemCount() { return entries.size(); }

        @Override public void onViewRecycled(@NonNull Holder holder) {
            Glide.with(holder.preview).clear(holder.preview);
            super.onViewRecycled(holder);
        }

        final class Holder extends RecyclerView.ViewHolder {
            final ImageView preview;
            final TextView title, subtitle;
            final ImageButton more;
            Holder(@NonNull View itemView) {
                super(itemView);
                preview = itemView.findViewById(R.id.fave_preview);
                title = itemView.findViewById(R.id.fave_title);
                subtitle = itemView.findViewById(R.id.fave_subtitle);
                more = itemView.findViewById(R.id.fave_more);
            }
        }
    }

    private static int typeIcon(FaveModels.Kind kind) {
        switch (kind) {
            case POST: return R.drawable.ic_menu_news;
            case PHOTO: return R.drawable.ic_menu_photos;
            case VIDEO: return R.drawable.ic_menu_videos;
            case LINK: return R.drawable.ic_favorites;
            case ARTICLE: return R.drawable.ic_favorites;
            default: return R.drawable.ic_favorites;
        }
    }
}
