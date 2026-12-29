package com.vktea.msg.info;

import android.app.Activity;
import android.content.ActivityNotFoundException;
import android.content.Context;
import android.content.Intent;
import android.net.Uri;
import android.os.Bundle;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.ProgressBar;
import android.widget.TextView;
import android.widget.Toast;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.fragment.app.Fragment;
import androidx.recyclerview.widget.GridLayoutManager;
import androidx.recyclerview.widget.RecyclerView;

import com.vktea.R;
import com.vktea.auth.Session;
import com.vktea.feed.PhotoViewerActivity;
import com.vktea.feed.VideoPlayerActivity;
import com.vktea.msg.ChatAttachment;
import com.vktea.msg.ChatAudioPlayer;
import com.vktea.msg.info.ChatInfoModels.Material;
import com.vktea.msg.info.ChatInfoModels.Page;
import com.vktea.util.Links;
import com.vktea.util.RecyclerSteady;

import java.util.ArrayList;

/** Вкладка с материалами переписки одного типа. */
public class ChatMaterialsFragment extends Fragment {
    /** Экран, которому принадлежит вкладка: один репозиторий на все вкладки. */
    public interface Source { ChatInfoRepository materialsRepository(); }

    private static final String ARG_PEER = "peer_id", ARG_TYPE = "type";
    /** За сколько строк до конца просится следующая страница. */
    private static final int AHEAD = 6;

    public static ChatMaterialsFragment newInstance(long peerId, String type) {
        ChatMaterialsFragment fragment = new ChatMaterialsFragment();
        Bundle args = new Bundle();
        args.putLong(ARG_PEER, peerId);
        args.putString(ARG_TYPE, type);
        fragment.setArguments(args);
        return fragment;
    }

    private RecyclerView list;
    private ProgressBar progress;
    private TextView state;
    private View retry;
    private ChatMaterialAdapter adapter;
    private ChatInfoRepository repository;
    private boolean ownRepository, loading, hasMore, failed, loaded;
    private ChatInfoError failure;
    private String type, nextFrom = "";
    private long peerId, session, request;
    private ChatAudioPlayer player;
    private final Runnable sessionUpdates = this::onSessionChanged;
    private final ChatMaterialAdapter.Listener clicks = new ChatMaterialAdapter.Listener() {
        @Override public void onPhotoClicked(int position) { openGallery(position); }
        @Override public void onMaterialClicked(Material material) { open(material); }
    };

    @Override public void onCreate(@Nullable Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        type = getArguments() == null ? ChatInfoModels.PHOTO : getArguments().getString(ARG_TYPE, ChatInfoModels.PHOTO);
        peerId = getArguments() == null ? 0 : getArguments().getLong(ARG_PEER, 0);
    }

    @Override @Nullable public View onCreateView(@NonNull LayoutInflater inflater, @Nullable ViewGroup container,
                                                 @Nullable Bundle savedInstanceState) {
        View view = inflater.inflate(R.layout.fragment_chat_materials, container, false);
        list = view.findViewById(R.id.chat_materials_list);
        progress = view.findViewById(R.id.chat_materials_progress);
        state = view.findViewById(R.id.chat_materials_state);
        retry = view.findViewById(R.id.chat_materials_retry);
        retry.setOnClickListener(v -> reload());
        if (adapter == null) adapter = new ChatMaterialAdapter(type, isModern(), clicks);
        list.setLayoutManager(new GridLayoutManager(requireContext(),
                ChatMaterialAdapter.kind(type) == ChatMaterialAdapter.PHOTO ? 3 : 1));
        list.setAdapter(adapter);
        RecyclerSteady.steady(list);
        list.addOnScrollListener(new RecyclerView.OnScrollListener() {
            @Override public void onScrolled(@NonNull RecyclerView recyclerView, int dx, int dy) {
                maybePage();
            }
        });
        bindRepository();
        render();
        return view;
    }

    private boolean isModern() {
        return com.vktea.ui.AppearanceSettings.isStyleB(requireContext());
    }

    private void bindRepository() {
        if (repository != null && !ownRepository) return;
        Activity activity = getActivity();
        if (activity instanceof Source) repository = ((Source) activity).materialsRepository();
        else { repository = ChatInfoRepository.create(requireContext()); ownRepository = true; }
        session = Session.generation();
    }

    @Override public void onStart() {
        super.onStart();
        Session.addChangeListener(sessionUpdates);
    }

    @Override public void onStop() {
        Session.removeChangeListener(sessionUpdates);
        super.onStop();
    }

    /** Вкладка читается, когда стала видимой: соседние вкладки не тратят запросы. */
    @Override public void onResume() {
        super.onResume();
        if (adapter != null && adapter.isEmpty() && !loading && !failed) reload();
    }

    @Override public void onDestroy() {
        if (ownRepository && repository != null) { repository.close(); repository = null; ownRepository = false; }
        if (player != null) player.close();
        super.onDestroy();
    }

    // ---- загрузка -------------------------------------------------------------------------------

    /** Первая страница заново: после ошибки, смены аккаунта или повторной попытки. */
    private void reload() {
        request++;
        nextFrom = "";
        hasMore = false;
        failed = false;
        loaded = false;
        adapter.clear();
        page("");
    }

    private void maybePage() {
        if (!hasMore || loading || failed) return;
        RecyclerView.LayoutManager manager = list.getLayoutManager();
        if (!(manager instanceof GridLayoutManager)) return;
        int last = ((GridLayoutManager) manager).findLastVisibleItemPosition();
        if (last >= adapter.getItemCount() - AHEAD && !nextFrom.isEmpty()) page(nextFrom);
    }

    private void page(String from) {
        if (repository == null || peerId == 0) return;
        loading = true;
        session = Session.generation();
        render();
        final long current = request;
        repository.materials(peerId, type, from, new ChatInfoRepository.Callback<Page<Material>>() {
            @Override public void success(Page<Material> page) {
                if (current != request || !isAdded() || adapter == null) return;
                loading = false;
                loaded = true;
                // Пустая страница означает конец списка, иначе короткая страница запросила бы саму себя.
                hasMore = page.hasMore && !page.items.isEmpty();
                nextFrom = page.nextFrom;
                adapter.submit(page);
                render();
                fill();
            }
            @Override public void error(ChatInfoError error) {
                if (current != request || !isAdded()) return;
                loading = false;
                failed = true;
                failure = error;
                render();
            }
        });
    }

    /** Короткая страница не вызывает прокрутку, поэтому следующую просим сами. */
    private void fill() {
        if (list != null) list.post(() -> { if (isAdded() && getView() != null) maybePage(); });
    }

    private void onSessionChanged() {
        // Тот же аккаунт с обновлённым токеном или другой аккаунт: список читается заново.
        // Уведомление, отправленное до подписки, относится к прежнему состоянию и игнорируется.
        if (!isAdded() || Session.generation() == session) return;
        if (!Session.isAuthorized(requireContext())) { requireActivity().finish(); return; }
        reload();
    }

    private void render() {
        if (progress == null || state == null || retry == null) return;
        boolean empty = adapter == null || adapter.isEmpty();
        progress.setVisibility(loading && empty ? View.VISIBLE : View.GONE);
        boolean explain = !loading && empty;
        state.setVisibility(explain ? View.VISIBLE : View.GONE);
        retry.setVisibility(explain && failed ? View.VISIBLE : View.GONE);
        if (!explain) return;
        if (failed) state.setText(ChatInfoTexts.error(requireContext(), R.string.chat_info_materials_error_code,
                R.string.chat_info_materials_error, failure));
        else if (loaded) state.setText(R.string.chat_info_materials_empty);
        else state.setText(R.string.chat_info_materials_loading);
    }

    // ---- открытие -------------------------------------------------------------------------------

    private void openGallery(int position) {
        Activity activity = getActivity();
        if (activity == null || adapter == null) return;
        ArrayList<String> urls = new ArrayList<>(adapter.photoUrls());
        if (urls.isEmpty()) return;
        int index = Math.max(0, Math.min(position, urls.size() - 1));
        activity.startActivity(new Intent(activity, PhotoViewerActivity.class)
                .putStringArrayListExtra(PhotoViewerActivity.EXTRA_PHOTOS, urls)
                .putExtra(PhotoViewerActivity.EXTRA_INDEX, index));
    }

    /** Тесты подменяют переходы, не запуская чужие экраны. */
    protected void open(Material material) {
        Activity activity = getActivity();
        if (activity == null || material == null) return;
        switch (ChatMaterialAdapter.kind(material.type)) {
            case ChatMaterialAdapter.VIDEO:
                activity.startActivity(new Intent(activity, VideoPlayerActivity.class)
                        .putExtra("owner_id", material.ownerId)
                        .putExtra("video_id", material.id)
                        .putExtra("access_key", material.accessKey)
                        .putExtra(VideoPlayerActivity.EXTRA_TITLE, material.title));
                break;
            case ChatMaterialAdapter.LINK:
                if (!Links.open(activity, material.url)) toast(R.string.documents_no_handler);
                break;
            case ChatMaterialAdapter.FILE:
                try {
                    activity.startActivity(new Intent(Intent.ACTION_VIEW, Uri.parse(material.url)));
                } catch (ActivityNotFoundException | SecurityException ignored) {
                    toast(R.string.documents_no_handler);
                }
                break;
            case ChatMaterialAdapter.AUDIO:
                if (material.id <= 0 || material.ownerId == 0) { toast(R.string.audio_connection_failed); break; }
                if (player == null) player = new ChatAudioPlayer(activity);
                player.play(new ChatAttachment("audio", material.title, "", material.thumb, material.url, 0, 0,
                        material.duration, material.id, material.ownerId, material.accessKey, null, null,
                        material.subtitle));
                break;
            default: openGallery(adapter.itemPosition(material));
        }
    }

    private void toast(int text) {
        Context context = getContext();
        if (context != null) Toast.makeText(context, text, Toast.LENGTH_SHORT).show();
    }
}
