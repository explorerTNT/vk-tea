package com.vktea.ui;

import android.app.Activity;
import android.content.Context;
import android.content.Intent;
import android.net.Uri;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.text.Editable;
import android.text.InputFilter;
import android.text.TextWatcher;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.EditText;
import android.widget.ArrayAdapter;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.ListView;
import android.widget.TextView;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.activity.result.ActivityResultLauncher;
import androidx.activity.result.contract.ActivityResultContracts;
import androidx.appcompat.app.AlertDialog;
import androidx.appcompat.widget.PopupMenu;
import androidx.core.content.ContextCompat;
import androidx.fragment.app.Fragment;
import androidx.lifecycle.ViewModelProvider;
import androidx.lifecycle.ViewModel;
import androidx.media3.common.MediaItem;
import androidx.media3.common.Player;
import androidx.media3.common.util.UnstableApi;
import androidx.media3.session.MediaController;
import androidx.recyclerview.widget.LinearLayoutManager;
import androidx.recyclerview.widget.RecyclerView;
import androidx.swiperefreshlayout.widget.SwipeRefreshLayout;

import com.google.common.util.concurrent.ListenableFuture;
import com.vktea.R;
import com.vktea.auth.AuthWebViewActivity;
import com.vktea.auth.Session;
import com.vktea.audio.AudioPlayback;
import com.vktea.audio.AudioSources;
import com.vktea.audio.AudioOfflineCache;
import com.vktea.audio.AudioQueueEnqueuer;
import com.vktea.audio.AudioQueueNotice;
import com.vktea.audio.AudioUi;
import com.vktea.audio.catalog.VkAudioError;
import com.vktea.audio.catalog.VkAudioTrack;
import com.vktea.audio.catalog.VkAudioPlaylist;
import com.vktea.audio.catalog.VkAudioPlaylistPager;
import com.vktea.audio.catalog.VkAudioRepository;
import com.vktea.audio.catalog.VkAudioViewModel;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CancellationException;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ThreadLocalRandom;

/** Account audio catalog. Loading library pages never changes the playback queue. */
@androidx.annotation.OptIn(markerClass = UnstableApi.class)
public class AudioFragment extends Fragment {
    private static final String SEARCH_QUERY = "audio_search_query";
    private static final String VOLATILE_SEARCH = "audio_volatile_search";
    private static final String VOLATILE_SESSION = "audio_volatile_session";
    private static final String SUPPRESS_AUTO_LOAD = "audio_suppress_auto_load";
    private static final String OFFLINE_MODE = "audio_offline_mode";
    private static final int MENU_LIBRARY = 1;
    private static final int MENU_REFRESH = 2;
    private static final int MENU_PLAYLISTS = 3;
    private static final int MENU_OFFLINE = 4;
    private static final int MENU_PLAYLIST_WEB = 5;
    private static final int MENU_PLAYLIST_RENAME = 6;
    private static final int MENU_PLAYLIST_DELETE = 7;
    private static final int MENU_RECOMMENDATIONS = 8;
    private static final int MENU_OFFLINE_STORAGE = 9;
    private static final int MENU_CLEAR_AUDIO_STATUS = 10;
    private static final int MENU_LOCAL_DOCUMENT = 11;
    private static final int MENU_BATCH_SELECT = 12;
    private static final int MENU_BATCH_PROGRESS = 13;

    /** In-memory only: a process restart must not revive an old account's picker result. */
    public static final class LocalPickerState extends ViewModel {
        long session = -1;
        @Nullable Uri selected;
        int flags;
    }
    /** Kept only in memory across rotation; never restores a previous account's query. */
    public static final class InlineSearchState extends ViewModel {
        String query = "";
        long session = -1;
        final List<VkAudioTrack> hints = new ArrayList<>();
    }
    private LocalPickerState localPicker;
    private InlineSearchState inlineSearch;
    private final ActivityResultLauncher<Intent> localDocument = registerForActivityResult(
            new ActivityResultContracts.StartActivityForResult(), result -> {
                if (localPicker == null) return;
                Intent data = result.getData();
                if (result.getResultCode() != Activity.RESULT_OK || data == null || data.getData() == null) {
                    localPicker.session = -1;
                    return;
                }
                if (!isAdded()) { localPicker.session = -1; return; }
                AudioQueueEnqueuer.Result grant = AudioQueueEnqueuer.captureLocalGrant(
                        requireContext(), data.getData(), data.getFlags(), localPicker.session);
                if (grant == AudioQueueEnqueuer.Result.SESSION_CHANGED || grant == AudioQueueEnqueuer.Result.UNAVAILABLE) {
                    localPicker.session = -1;
                    android.widget.Toast.makeText(requireContext(), enqueueMessage(grant), android.widget.Toast.LENGTH_LONG).show();
                    return;
                }
                localPicker.selected = data.getData();
                localPicker.flags = data.getFlags();
                deliverLocalDocument();
            });

    private String searchQuery = "";
    private boolean volatileSearch;
    private long volatileSearchSession = -1;
    private boolean suppressAutomaticLoad;
    @Nullable private String pendingArtistSearch;
    private long pendingArtistSession;
    @Nullable private String pendingSimilarTarget;
    private long pendingSimilarSession;
    private boolean connectionFailed;
    private boolean offlineMode;
    private long offlineItemsSession = -1;
    private boolean actionPending;
    private int actionMessage;
    private VkAudioViewModel catalog;
    private VkAudioViewModel.State libraryState;
    private final List<MediaItem> libraryItems = new ArrayList<>();
    private ListenableFuture<MediaController> controllerFuture;
    private MediaController controller;
    private AudioQueueAdapter queueAdapter;
    private RecyclerView list;
    private SwipeRefreshLayout refresh;
    private TextView shuffle;
    private TextView sourceLabel;
    @Nullable private TextView styleBLibraryTab, styleBRecommendationsTab, styleBOfflineTab, styleBPlaylistsTab;
    @Nullable private View styleBPlaylistHeader;
    @Nullable private TextView styleBPlaylistDescription, styleBPlaylistPlay;
    private TextView status;
    private TextView empty;
    private TextView retry;
    private View messageRow;
    private View emptyState;
    private View loading;
    private View loadMore;
    @Nullable private EditText searchInput;
    @Nullable private View searchSuggestionsScroll;
    @Nullable private LinearLayout searchSuggestions;
    private final Handler searchHandler = new Handler(Looper.getMainLooper());
    @Nullable private Runnable pendingSearch;
    private boolean changingSearchInput, searchNeedsLibraryRestore, searchRateLimited;
    private AlertDialog playlistDialog;
    private AlertDialog batchSelectionDialog;
    private AlertDialog batchProgressDialog;
    private final Runnable artistSessionUpdates = () -> {
        if (Looper.myLooper() == Looper.getMainLooper()) clearStaleArtistSearch();
        else searchHandler.post(this::clearStaleArtistSearch);
    };

    /** One in-memory handoff; neither query nor token is placed in fragment arguments. */
    public static AudioFragment forArtistSearch(String artist, long sessionGeneration) {
        AudioFragment fragment = new AudioFragment();
        fragment.pendingArtistSearch = artist;
        fragment.pendingArtistSession = sessionGeneration;
        return fragment;
    }

    /** Recommendation target stays in memory only, not fragment arguments. */
    public static AudioFragment forSimilarTracks(String target, long sessionGeneration) {
        AudioFragment fragment = new AudioFragment();
        fragment.pendingSimilarTarget = target;
        fragment.pendingSimilarSession = sessionGeneration;
        return fragment;
    }

    private final Player.Listener playerListener = new Player.Listener() {
        @Override public void onEvents(@NonNull Player player, @NonNull Player.Events events) {
            render();
        }
    };

    @Override
    public void onCreate(@Nullable Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        localPicker = new ViewModelProvider(this).get(LocalPickerState.class);
        inlineSearch = new ViewModelProvider(this).get(InlineSearchState.class);
        if (inlineSearch.session == -1) inlineSearch.session = Session.generation();
        if (savedInstanceState != null) {
            searchQuery = savedInstanceState.getString(SEARCH_QUERY, "");
            volatileSearch = savedInstanceState.getBoolean(VOLATILE_SEARCH, false);
            volatileSearchSession = savedInstanceState.getLong(VOLATILE_SESSION, -1);
            suppressAutomaticLoad = savedInstanceState.getBoolean(SUPPRESS_AUTO_LOAD, false);
            offlineMode = savedInstanceState.getBoolean(OFFLINE_MODE, false);
        }
        catalog = new ViewModelProvider(this, createCatalogFactory()).get(VkAudioViewModel.class);
        searchNeedsLibraryRestore = catalog.isSearch();
        if (volatileSearch) {
            // A retained ViewModel survives rotation; process death deliberately drops the query.
            searchQuery = inlineSearch.session == Session.generation() ? inlineSearch.query
                    : catalog.isSearch() ? catalog.getQuery() : "";
            if (searchQuery.isEmpty() && !catalog.isSearch() && !catalog.isRecommendations()) volatileSearch = false;
        }
        clearStaleArtistSearch();
        if (suppressAutomaticLoad) actionMessage = R.string.audio_search_session_changed;
        Session.addChangeListener(artistSessionUpdates);
        libraryState = catalog.getCurrentState();
    }

    /** Allows offline tests to provide a repository without changing production transport. */
    protected ViewModelProvider.Factory createCatalogFactory() {
        return new VkAudioViewModel.Factory(requireContext());
    }

    @Nullable
    @Override
    public View onCreateView(@NonNull LayoutInflater inflater, @Nullable ViewGroup container,
                             @Nullable Bundle savedInstanceState) {
        return inflater.inflate(R.layout.fragment_audio, container, false);
    }

    @Override
    public void onViewCreated(@NonNull View view, @Nullable Bundle savedInstanceState) {
        shuffle = view.findViewById(R.id.audio_list_shuffle);
        sourceLabel = view.findViewById(R.id.audio_source_label);
        status = view.findViewById(R.id.audio_status);
        empty = view.findViewById(R.id.audio_empty);
        emptyState = view.findViewById(R.id.audio_list_empty_state);
        messageRow = view.findViewById(R.id.audio_list_message_row);
        retry = view.findViewById(R.id.audio_list_retry);
        loading = view.findViewById(R.id.audio_list_loading);
        loadMore = view.findViewById(R.id.audio_list_load_more);
        refresh = view.findViewById(R.id.audio_list_refresh);
        list = view.findViewById(R.id.audio_queue);
        setupInlineSearch(view);
        if (AppearanceSettings.isStyleB(requireContext())) {
            view.setBackgroundColor(0xFF141119);
            shuffle.setBackgroundResource(R.drawable.style_b_audio_shuffle);
            sourceLabel.setTextColor(0xFFF9F5FB);
            sourceLabel.setTextSize(17);
            sourceLabel.setTypeface(sourceLabel.getTypeface(), android.graphics.Typeface.BOLD);
            // Keep the search, section title and shuffle within a compact header on phones.
            LinearLayout page = (LinearLayout) sourceLabel.getParent();
            int position = page.indexOfChild(sourceLabel);
            page.removeView(sourceLabel);
            page.removeView(shuffle);
            LinearLayout header = new LinearLayout(requireContext());
            header.setGravity(android.view.Gravity.CENTER_VERTICAL);
            int height = Math.round(48 * getResources().getDisplayMetrics().density);
            sourceLabel.setSingleLine(true);
            sourceLabel.setEllipsize(android.text.TextUtils.TruncateAt.END);
            sourceLabel.setPadding(sourceLabel.getPaddingLeft(), 0, sourceLabel.getPaddingRight(), 0);
            header.addView(createStyleBSourceTabs(), new LinearLayout.LayoutParams(0, height, 1));
            shuffle.setGravity(android.view.Gravity.CENTER);
            shuffle.setPadding(0, 0, 0, 0);
            shuffle.setCompoundDrawablePadding(0);
            header.addView(shuffle, new LinearLayout.LayoutParams(height, height));
            page.addView(header, position, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, height));
            page.addView(sourceLabel, position + 1, new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, Math.round(36 * getResources().getDisplayMetrics().density)));
            page.addView(createStyleBPlaylistHeader(), position + 2, new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        }
        LinearLayoutManager layout = new LinearLayoutManager(requireContext());
        list.setLayoutManager(layout);
        queueAdapter = new AudioQueueAdapter(requireContext(), new AudioQueueAdapter.Callback() {
            @Override public void onTrackClick(int index) { playLibrary(index, false); }
            @Override public void onTrackLongClick(View anchor, int index) {
                if (index >= 0 && index < libraryItems.size()) {
                    if (offlineMode) {
                        synchronized (Session.class) {
                            if (offlineItemsSession != Session.generation()) { showTrackSessionChanged(); return; }
                            AudioUi.showCatalogActions(requireActivity(), anchor, libraryItems.get(index), weakRender(AudioFragment.this));
                        }
                    }
                    else showTrackActions(anchor, libraryState.items.get(index));
                }
            }
        });
        queueAdapter.setQuery(catalog.isSearch() ? "" : searchQuery);
        list.setAdapter(queueAdapter);
        list.addOnScrollListener(new RecyclerView.OnScrollListener() {
            @Override public void onScrolled(@NonNull RecyclerView view, int dx, int dy) {
                if (dy > 0 && !offlineMode && libraryState != null
                        && libraryState.hasMore && !libraryState.loading && libraryState.error == null
                        && layout.findLastVisibleItemPosition() >= queueAdapter.getItemCount() - 5) {
                    catalog.loadNext();
                }
            }
        });
        refresh.setColorSchemeColors(AppearanceSettings.isStyleB(requireContext()) ? 0xFFC69AFF
                : ContextCompat.getColor(requireContext(), R.color.audio_accent));
        refresh.setOnChildScrollUpCallback((parent, child) -> list.canScrollVertically(-1));
        refresh.setOnRefreshListener(() -> {
            suppressAutomaticLoad = false;
            actionMessage = 0;
            if (offlineMode) render(); else catalog.refresh();
        });
        retry.setOnClickListener(v -> {
            if (searchRateLimited && !offlineMode && searchQuery.trim().isEmpty()) {
                searchRateLimited = false;
                searchNeedsLibraryRestore = false;
                catalog.showLibrary();
            } else if (searchRateLimited && !offlineMode && canSearchVk(searchQuery)) {
                searchRateLimited = false;
                if (catalog.isSearch() && searchQuery.trim().equals(catalog.getQuery())) catalog.retry();
                else startInlineSearch(searchQuery.trim(), Session.generation());
            } else catalog.retry();
        });
        loadMore.setOnClickListener(v -> catalog.loadNext());
        shuffle.setOnClickListener(v -> {
            if (!libraryItems.isEmpty()) {
                List<Integer> available = new ArrayList<>();
                for (int i = 0; i < libraryItems.size(); i++) {
                    if (!Boolean.FALSE.equals(libraryItems.get(i).mediaMetadata.isPlayable)) available.add(i);
                }
                if (!available.isEmpty()) {
                    playLibrary(available.get(ThreadLocalRandom.current().nextInt(available.size())), true);
                }
            }
        });
        catalog.getState().observe(getViewLifecycleOwner(), state -> {
            libraryState = state;
            if (state.error != null && state.error.kind == VkAudioError.Kind.RATE_LIMITED) searchRateLimited = true;
            if (!catalog.isSearch() && !catalog.isRecommendations() && catalog.getPlaylist() == null
                    && catalog.getItemsSessionGeneration() == Session.generation()) {
                inlineSearch.session = Session.generation();
                inlineSearch.hints.clear();
                inlineSearch.hints.addAll(state.items);
            }
            renderSearchSuggestions();
            render();
        });
        catalog.getPlaylistMutationEvent().observe(getViewLifecycleOwner(), event -> {
            if (event == null || !event.consume()) return;
            if (event.error == null) {
                android.widget.Toast.makeText(requireContext(), R.string.audio_change_success,
                        android.widget.Toast.LENGTH_SHORT).show();
            } else if (event.error.kind == VkAudioError.Kind.NETWORK || event.error.kind == VkAudioError.Kind.HTTP
                    || event.error.kind == VkAudioError.Kind.MALFORMED_RESPONSE) {
                android.widget.Toast.makeText(requireContext(), R.string.audio_playlist_change_unconfirmed,
                        android.widget.Toast.LENGTH_LONG).show();
            } else if (event.error.kind == VkAudioError.Kind.AUTH_REQUIRED) {
                android.widget.Toast.makeText(requireContext(), R.string.audio_playlist_auth_unconfirmed,
                        android.widget.Toast.LENGTH_LONG).show();
            } else {
                android.widget.Toast.makeText(requireContext(), errorMessage(event.error),
                        android.widget.Toast.LENGTH_LONG).show();
            }
        });
        boolean artistStarted = false;
        if (pendingArtistSearch != null) {
            String artist = pendingArtistSearch;
            pendingArtistSearch = null;
            synchronized (Session.class) {
                if (Session.generation() == pendingArtistSession && Session.isAuthorized(requireContext())) {
                    offlineMode = false;
                    volatileSearch = true;
                    volatileSearchSession = pendingArtistSession;
                    searchQuery = artist;
                    inlineSearch.query = artist;
                    inlineSearch.session = pendingArtistSession;
                    queueAdapter.setQuery("");
                    catalog.search(artist);
                    artistStarted = true;
                } else {
                    suppressAutomaticLoad = true;
                    actionMessage = R.string.audio_search_session_changed;
                }
            }
        }
        if (pendingSimilarTarget != null) {
            String target = pendingSimilarTarget;
            pendingSimilarTarget = null;
            synchronized (Session.class) {
                if (Session.generation() == pendingSimilarSession && Session.isAuthorized(requireContext())) {
                    offlineMode = false;
                    volatileSearch = true;
                    volatileSearchSession = pendingSimilarSession;
                    searchQuery = "";
                    queueAdapter.setQuery("");
                    catalog.showRecommendations(target);
                    artistStarted = true;
                } else {
                    suppressAutomaticLoad = true;
                    actionMessage = R.string.audio_search_session_changed;
                }
            }
        }
        if (!artistStarted && !suppressAutomaticLoad
                && (offlineMode || !canSearchVk(searchQuery) || searchQuery.trim().equals(catalog.getQuery())))
            catalog.ensureLoaded();
        syncSearchInput();
        if (!offlineMode && canSearchVk(searchQuery) && !searchQuery.trim().equals(catalog.getQuery()))
            scheduleInlineSearch(searchQuery.trim());
        render();
    }

    public void showAudioMenu(View anchor) {
        if (!isAdded() || queueAdapter == null) return;
        PopupMenu menu = new PopupMenu(audioTheme(), anchor);
        final long menuSession = Session.generation();
        menu.getMenu().add(0, MENU_LIBRARY, 0, R.string.audio_list_my_audio)
                .setCheckable(true).setChecked(!offlineMode && !catalog.isSearch()
                        && !catalog.isRecommendations() && catalog.getPlaylist() == null);
        menu.getMenu().add(0, MENU_PLAYLISTS, 1, R.string.audio_playlists);
        menu.getMenu().add(0, MENU_OFFLINE, 2, R.string.audio_offline_library);
        menu.getMenu().add(0, MENU_OFFLINE_STORAGE, 3, R.string.audio_storage_menu);
        menu.getMenu().add(0, MENU_BATCH_SELECT, 3, R.string.audio_batch_select_menu)
                .setEnabled(!offlineMode && libraryState != null && !libraryState.items.isEmpty());
        menu.getMenu().add(0, MENU_BATCH_PROGRESS, 3, R.string.audio_batch_progress_menu)
                .setEnabled(com.vktea.audio.AudioBatchDownload.state().total > 0);
        menu.getMenu().add(0, MENU_LOCAL_DOCUMENT, 4, R.string.audio_local_add);
        menu.getMenu().add(0, MENU_CLEAR_AUDIO_STATUS, 4, R.string.audio_broadcast_clear_status)
                .setEnabled(AudioUi.canClearBroadcastStatus());
        menu.getMenu().add(0, MENU_RECOMMENDATIONS, 3, R.string.audio_personal_recommendations)
                .setCheckable(true).setChecked(!offlineMode && catalog.isPersonalRecommendations());
        VkAudioPlaylist selectedPlaylist = !offlineMode ? catalog.getPlaylist() : null;
        if (selectedPlaylist != null) {
            menu.getMenu().add(0, MENU_PLAYLIST_WEB, 3, R.string.audio_playlist_open_vk);
            if (canRenamePlaylist(selectedPlaylist))
                menu.getMenu().add(0, MENU_PLAYLIST_RENAME, 4, R.string.audio_playlist_rename).setEnabled(!actionPending && !catalog.isPlaylistMutationPending());
            if (canDeletePlaylist(selectedPlaylist))
                menu.getMenu().add(0, MENU_PLAYLIST_DELETE, 5, R.string.audio_playlist_delete).setEnabled(!actionPending && !catalog.isPlaylistMutationPending());
        }
        menu.getMenu().add(0, MENU_REFRESH, 1, R.string.audio_list_refresh)
                .setEnabled(libraryState == null || !libraryState.loading);
        menu.setOnMenuItemClickListener(item -> {
            if (item.getItemId() == MENU_LIBRARY) {
                showMusicLibrary();
            } else if (item.getItemId() == MENU_PLAYLISTS) {
                showPlaylists(null);
            } else if (item.getItemId() == MENU_OFFLINE_STORAGE) {
                com.vktea.audio.AudioCacheManagerDialog.show(requireActivity());
            } else if (item.getItemId() == MENU_BATCH_SELECT) {
                showBatchSelection(menuSession);
            } else if (item.getItemId() == MENU_BATCH_PROGRESS) {
                showBatchProgress(menuSession);
            } else if (item.getItemId() == MENU_LOCAL_DOCUMENT) {
                chooseLocalDocument(menuSession);
            } else if (item.getItemId() == MENU_CLEAR_AUDIO_STATUS) {
                AudioUi.showClearBroadcastStatus(requireActivity(), menuSession);
            } else if (item.getItemId() == MENU_RECOMMENDATIONS) {
                showPersonalRecommendations(menuSession);
            } else if (item.getItemId() == MENU_OFFLINE) {
                showOfflineMusic();
            } else if (item.getItemId() == MENU_PLAYLIST_WEB && selectedPlaylist != null) {
                startActivity(new Intent(requireContext(), AuthWebViewActivity.class)
                        .setData(Uri.parse(selectedPlaylist.webUrl())));
            } else if (item.getItemId() == MENU_PLAYLIST_RENAME && selectedPlaylist != null) {
                renamePlaylist(selectedPlaylist);
            } else if (item.getItemId() == MENU_PLAYLIST_DELETE && selectedPlaylist != null) {
                confirmDeletePlaylist(selectedPlaylist);
            } else if (item.getItemId() == MENU_REFRESH) {
                suppressAutomaticLoad = false;
                actionMessage = 0;
                if (offlineMode) render(); else catalog.refresh();
            }
            return true;
        });
        menu.show();
    }

    /** Real library destinations, presented as compact shortcuts in the modern layout. */
    private View createStyleBSourceTabs() {
        android.widget.HorizontalScrollView scroll = new android.widget.HorizontalScrollView(requireContext());
        scroll.setHorizontalScrollBarEnabled(false);
        LinearLayout row = new LinearLayout(requireContext());
        row.setGravity(android.view.Gravity.CENTER_VERTICAL);
        int side = Math.round(12 * getResources().getDisplayMetrics().density);
        row.setPadding(side, 0, side, 0);
        scroll.addView(row, new android.widget.HorizontalScrollView.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.MATCH_PARENT));
        styleBLibraryTab = sourceTab(row, R.id.style_b_music_library_tab, R.string.audio_style_b_my_music, this::showMusicLibrary);
        styleBRecommendationsTab = sourceTab(row, R.id.style_b_music_recommendations_tab, R.string.audio_style_b_for_you,
                () -> showPersonalRecommendations(Session.generation()));
        styleBOfflineTab = sourceTab(row, R.id.style_b_music_offline_tab, R.string.audio_style_b_downloaded, this::showOfflineMusic);
        styleBPlaylistsTab = sourceTab(row, R.id.style_b_music_playlists_tab, R.string.audio_playlists, () -> showPlaylists(null));
        return scroll;
    }

    private TextView sourceTab(LinearLayout row, int id, int label, Runnable action) {
        TextView tab = new TextView(requireContext());
        tab.setId(id);
        tab.setText(label);
        tab.setTextSize(13);
        tab.setGravity(android.view.Gravity.CENTER);
        tab.setSingleLine(true);
        tab.setClickable(true);
        tab.setFocusable(true);
        int horizontal = Math.round(14 * getResources().getDisplayMetrics().density);
        tab.setPadding(horizontal, 0, horizontal, 0);
        LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT,
                Math.round(40 * getResources().getDisplayMetrics().density));
        params.setMarginEnd(Math.round(6 * getResources().getDisplayMetrics().density));
        row.addView(tab, params);
        tab.setOnClickListener(v -> {
            if (!isAdded() || getView() == null) return;
            if (searchInput != null) {
                android.view.inputmethod.InputMethodManager ime = (android.view.inputmethod.InputMethodManager)
                        requireContext().getSystemService(Context.INPUT_METHOD_SERVICE);
                if (ime != null) ime.hideSoftInputFromWindow(searchInput.getWindowToken(), 0);
                searchInput.clearFocus();
            }
            action.run();
        });
        return tab;
    }

    private View createStyleBPlaylistHeader() {
        LinearLayout header = new LinearLayout(requireContext());
        header.setId(R.id.style_b_playlist_header);
        header.setOrientation(LinearLayout.VERTICAL);
        int side = Math.round(12 * getResources().getDisplayMetrics().density);
        header.setPadding(side, 0, side, side / 2);
        TextView play = new TextView(requireContext());
        play.setId(R.id.style_b_playlist_play);
        play.setText(R.string.audio_style_b_playlist_play);
        play.setTextColor(android.graphics.Color.BLACK);
        play.setTextSize(14);
        play.setGravity(android.view.Gravity.CENTER);
        play.setBackgroundResource(R.drawable.style_b_profile_primary);
        play.setClickable(true);
        play.setFocusable(true);
        play.setOnClickListener(v -> {
            for (int i = 0; i < libraryItems.size(); i++) {
                if (!Boolean.FALSE.equals(libraryItems.get(i).mediaMetadata.isPlayable)) {
                    playLibrary(i, false);
                    return;
                }
            }
        });
        header.addView(play, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT,
                Math.round(48 * getResources().getDisplayMetrics().density)));
        TextView description = new TextView(requireContext());
        description.setId(R.id.style_b_playlist_description);
        description.setTextColor(com.vktea.ui.TeaColors.get(requireContext(), R.color.almost_black));
        description.setTextSize(14);
        description.setMaxLines(3);
        description.setEllipsize(android.text.TextUtils.TruncateAt.END);
        LinearLayout.LayoutParams descParams = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT);
        descParams.topMargin = side / 2;
        header.addView(description, descParams);
        header.setVisibility(View.GONE);
        styleBPlaylistHeader = header;
        styleBPlaylistDescription = description;
        styleBPlaylistPlay = play;
        return header;
    }

    private void updateStyleBSourceTabs() {
        if (styleBLibraryTab == null) return;
        setSourceTabSelected(styleBLibraryTab, !offlineMode && !catalog.isSearch()
                && !catalog.isRecommendations() && catalog.getPlaylist() == null);
        setSourceTabSelected(styleBRecommendationsTab, !offlineMode && catalog.isPersonalRecommendations());
        setSourceTabSelected(styleBOfflineTab, offlineMode);
        setSourceTabSelected(styleBPlaylistsTab, !offlineMode && catalog.getPlaylist() != null);
    }

    private void setSourceTabSelected(TextView tab, boolean selected) {
        tab.setSelected(selected);
        tab.setBackgroundResource(selected ? R.drawable.style_b_profile_primary : R.drawable.style_b_audio_field);
        tab.setTextColor(selected ? android.graphics.Color.BLACK
                : com.vktea.ui.TeaColors.get(requireContext(), R.color.almost_black));
    }

    private void showMusicLibrary() {
        suppressAutomaticLoad = false;
        actionMessage = 0;
        volatileSearch = false;
        volatileSearchSession = -1;
        offlineMode = false;
        setSearchQuery("");
        catalog.showLibrary();
        list.scrollToPosition(0);
    }

    private void showOfflineMusic() {
        suppressAutomaticLoad = false;
        actionMessage = 0;
        if (volatileSearch) catalog.clearSource();
        volatileSearch = false;
        volatileSearchSession = -1;
        offlineMode = true;
        setSearchQuery("");
        render();
    }

    /** The picker is a snapshot of visible, already loaded VK tracks, never the full library. */
    private void showBatchSelection(long expectedGeneration) {
        if (!isAdded() || getView() == null || queueAdapter == null || offlineMode || libraryState == null) return;
        final List<VkAudioTrack> visible = new ArrayList<>();
        synchronized (Session.class) {
            if (expectedGeneration != Session.generation() || !Session.isAuthorized(requireContext())
                    || catalog.getItemsSessionGeneration() != expectedGeneration) {
                showTrackSessionChanged(); return;
            }
            for (int position = 0; position < queueAdapter.getItemCount(); position++) {
                int index = queueAdapter.libraryIndexAt(position);
                if (index >= 0 && index < libraryState.items.size()) {
                    VkAudioTrack track = libraryState.items.get(index);
                    if (track != null && track.available) visible.add(track);
                }
            }
        }
        if (batchSelectionDialog != null && batchSelectionDialog.isShowing()) return;
        batchSelectionDialog = AudioBatchDialog.showSelection(audioTheme(), visible,
                libraryState.hasMore, expectedGeneration, selected -> {
                    Context application;
                    List<MediaItem> items = new ArrayList<>();
                    synchronized (Session.class) {
                        if (!isAdded() || getView() == null || expectedGeneration != Session.generation()
                                || !Session.isAuthorized(requireContext()) || offlineMode
                                || catalog.getItemsSessionGeneration() != expectedGeneration
                                || !catalog.getCurrentState().items.containsAll(selected)) {
                            return com.vktea.audio.AudioBatchDownload.StartResult.AUTH;
                        }
                        application = requireContext().getApplicationContext();
                        AudioSources.rememberTracks(application, selected);
                        for (VkAudioTrack track : selected) items.add(track.toMediaItem());
                    }
                    // start() rechecks expectedGeneration under Session.class; UI listeners are notified outside it.
                    return com.vktea.audio.AudioBatchDownload.start(application, items, expectedGeneration);
                }, () -> showBatchProgress(expectedGeneration));
    }

    private void showBatchProgress(long expectedGeneration) {
        if (!isAdded() || getView() == null || expectedGeneration != Session.generation()) return;
        if (batchProgressDialog != null && batchProgressDialog.isShowing()) return;
        batchProgressDialog = AudioBatchDialog.showProgress(audioTheme(), expectedGeneration);
    }

    private void chooseLocalDocument(long expectedSession) {
        synchronized (Session.class) {
            Session.Snapshot current = Session.snapshot(requireContext());
            if (current.generation != expectedSession || current.token == null || current.token.isEmpty()
                    || current.userId == null || current.userId.isEmpty()) { showTrackSessionChanged(); return; }
            localPicker.session = expectedSession;
            localPicker.selected = null;
            Intent picker = new Intent(Intent.ACTION_OPEN_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE)
                    .setType("audio/*").addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION
                            | Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION);
            try { localDocument.launch(picker); }
            catch (RuntimeException unavailable) {
                localPicker.session = -1;
                android.widget.Toast.makeText(requireContext(), R.string.audio_local_picker_unavailable,
                        android.widget.Toast.LENGTH_LONG).show();
            }
        }
    }

    private void deliverLocalDocument() {
        if (!isAdded() || localPicker == null || localPicker.selected == null) return;
        // The controller reconnects asynchronously after the document picker closes.
        Player player = playbackPlayer();
        if (player == null && localPicker.session == Session.generation() && !connectionFailed) return;
        Uri selected = localPicker.selected;
        int flags = localPicker.flags;
        long session = localPicker.session;
        localPicker.selected = null;
        localPicker.session = -1;
        AudioQueueEnqueuer.Result result = AudioQueueEnqueuer.requestLocal(requireContext(), player, selected, flags, session);
        android.widget.Toast.makeText(requireContext(), enqueueMessage(result), android.widget.Toast.LENGTH_LONG).show();
    }

    void showPersonalRecommendations(long menuSession) {
        if (!isAdded() || getView() == null) return;
        synchronized (Session.class) {
            Session.Snapshot current = Session.snapshot(requireContext());
            if (current.generation != menuSession || current.token == null || current.token.isEmpty()
                    || current.userId == null || current.userId.isEmpty()
                    || com.vktea.pin.PinGuard.isLocked(requireContext())) {
                showTrackSessionChanged();
                return;
            }
            suppressAutomaticLoad = false;
            actionMessage = 0;
            offlineMode = false;
            cancelInlineSearch();
            searchNeedsLibraryRestore = false;
            setSearchQuery("");
            volatileSearch = true;
            volatileSearchSession = current.generation;
            catalog.showPersonalRecommendations();
            list.scrollToPosition(0);
        }
    }

    /** The toolbar action focuses the search field already at the top of the list. */
    public void showAudioSearch() {
        if (!isAdded() || searchInput == null) return;
        searchInput.requestFocus();
        searchInput.setSelection(searchInput.length());
        android.view.inputmethod.InputMethodManager ime = (android.view.inputmethod.InputMethodManager)
                requireContext().getSystemService(Context.INPUT_METHOD_SERVICE);
        if (ime != null) ime.showSoftInput(searchInput, android.view.inputmethod.InputMethodManager.SHOW_IMPLICIT);
        renderSearchSuggestions();
    }

    private void setupInlineSearch(View view) {
        searchInput = view.findViewById(R.id.audio_inline_search_input);
        searchSuggestions = view.findViewById(R.id.audio_inline_suggestions);
        searchSuggestionsScroll = view.findViewById(R.id.audio_inline_suggestions_scroll);
        styleAudioInput(searchInput);
        searchInput.setText(searchQuery);
        view.findViewById(R.id.audio_inline_search_clear).setOnClickListener(v -> searchInput.setText(""));
        searchInput.setOnFocusChangeListener((v, focused) -> renderSearchSuggestions());
        searchInput.setOnEditorActionListener((v, action, event) -> {
            if (action != android.view.inputmethod.EditorInfo.IME_ACTION_SEARCH) return false;
            cancelInlineSearch();
            if (!offlineMode && !searchRateLimited && canSearchVk(searchQuery))
                startInlineSearch(searchQuery.trim(), Session.generation());
            return true;
        });
        searchInput.addTextChangedListener(new TextWatcher() {
            @Override public void beforeTextChanged(CharSequence s, int start, int count, int after) { }
            @Override public void onTextChanged(CharSequence s, int start, int before, int count) {
                if (!changingSearchInput) inlineSearchChanged(s.toString());
            }
            @Override public void afterTextChanged(Editable editable) { }
        });
    }

    private void inlineSearchChanged(String value) {
        if (queueAdapter == null) return;
        cancelInlineSearch();
        searchQuery = value;
        inlineSearch.query = value;
        inlineSearch.session = Session.generation();
        volatileSearch = !value.trim().isEmpty();
        volatileSearchSession = volatileSearch ? inlineSearch.session : -1;
        actionMessage = 0;
        if (!offlineMode && !searchRateLimited && (catalog.isSearch() || catalog.isRecommendations())) {
            catalog.clearSource(); // Cancel the previous query as soon as the text changes.
            searchNeedsLibraryRestore = true;
        }
        queueAdapter.setQuery(value);
        if (!offlineMode && value.trim().isEmpty() && searchNeedsLibraryRestore && !searchRateLimited) {
            searchNeedsLibraryRestore = false;
            catalog.showLibrary();
        } else if (!offlineMode && canSearchVk(value) && !searchRateLimited) {
            scheduleInlineSearch(value.trim());
        }
        renderSearchSuggestions();
        render();
    }

    private void scheduleInlineSearch(String query) {
        cancelInlineSearch();
        long session = Session.generation();
        pendingSearch = () -> {
            pendingSearch = null;
            if (query.equals(searchQuery.trim())) startInlineSearch(query, session);
        };
        searchHandler.postDelayed(pendingSearch, 600);
    }

    private void cancelInlineSearch() {
        if (pendingSearch != null) searchHandler.removeCallbacks(pendingSearch);
        pendingSearch = null;
    }

    private void startInlineSearch(String query, long expectedSession) {
        if (!isAdded() || getView() == null || offlineMode || searchRateLimited || !canSearchVk(query)) return;
        synchronized (Session.class) {
            if (expectedSession != Session.generation() || !Session.isAuthorized(requireContext())
                    || com.vktea.pin.PinGuard.isLocked(requireContext())) return;
            if (catalog.isSearch() && query.equals(catalog.getQuery())) return;
            suppressAutomaticLoad = false;
            actionMessage = 0;
            searchNeedsLibraryRestore = true;
            volatileSearch = true;
            volatileSearchSession = expectedSession;
            queueAdapter.setQuery("");
            catalog.search(query);
            list.scrollToPosition(0);
        }
    }

    private static boolean canSearchVk(String query) {
        String trimmed = query == null ? "" : query.trim();
        return trimmed.codePointCount(0, trimmed.length()) >= 2;
    }

    private void renderSearchSuggestions() {
        if (searchSuggestions == null || searchSuggestionsScroll == null || searchInput == null) return;
        searchSuggestions.removeAllViews();
        if (!searchInput.hasFocus() || inlineSearch.session != Session.generation()) {
            searchSuggestionsScroll.setVisibility(View.GONE);
            return;
        }
        TextView recommendations = newSuggestion(getString(R.string.audio_personal_recommendations));
        recommendations.setOnClickListener(v -> showPersonalRecommendations(Session.generation()));
        searchSuggestions.addView(recommendations);
        List<String> hints = AudioSearchSuggestions.select(inlineSearch.hints, searchQuery, 4);
        if (!hints.isEmpty()) {
            TextView label = new TextView(requireContext());
            label.setText(R.string.audio_search_local_hints);
            label.setTextSize(12);
            label.setTextColor(com.vktea.ui.TeaColors.get(requireContext(), R.color.audio_secondary));
            label.setGravity(android.view.Gravity.CENTER_VERTICAL);
            int margin = Math.round(8 * getResources().getDisplayMetrics().density);
            label.setPadding(margin, 0, margin, 0);
            searchSuggestions.addView(label);
        }
        for (String hint : hints) {
            TextView suggestion = newSuggestion(hint);
            suggestion.setOnClickListener(v -> {
                if (searchInput != null) { searchInput.setText(hint); searchInput.setSelection(searchInput.length()); }
            });
            searchSuggestions.addView(suggestion);
        }
        searchSuggestionsScroll.setVisibility(View.VISIBLE);
    }

    private TextView newSuggestion(String label) {
        TextView view = new TextView(requireContext());
        view.setText(label);
        view.setSingleLine(true);
        view.setEllipsize(android.text.TextUtils.TruncateAt.END);
        view.setMaxWidth(Math.round(180 * getResources().getDisplayMetrics().density));
        view.setTextColor(com.vktea.ui.TeaColors.get(requireContext(), R.color.audio_accent));
        view.setBackgroundResource(AppearanceSettings.isStyleB(requireContext())
                ? R.drawable.style_b_audio_field : android.R.drawable.list_selector_background);
        int pad = Math.round(10 * getResources().getDisplayMetrics().density);
        view.setPadding(pad, pad / 2, pad, pad / 2);
        LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT,
                ViewGroup.LayoutParams.WRAP_CONTENT);
        params.setMarginEnd(pad / 2);
        view.setLayoutParams(params);
        view.setClickable(true);
        view.setFocusable(true);
        return view;
    }

    private Context audioTheme() {
        android.view.ContextThemeWrapper themed = new android.view.ContextThemeWrapper(
                requireContext(), R.style.Theme_VKTea_AudioPlayer);
        if (AppearanceSettings.isStyleB(requireContext())) {
            themed.getTheme().applyStyle(R.style.TeaPaletteStyleB, true);
            themed.getTheme().applyStyle(R.style.StyleBAudioDialogOverlay, true);
        }
        return themed;
    }

    private void styleAudioInput(EditText input) {
        if (!AppearanceSettings.isStyleB(requireContext())) return;
        input.setBackgroundResource(R.drawable.style_b_audio_field);
        input.setTextColor(0xFFF9F5FB);
        input.setHintTextColor(0xFFC2B9C8);
        int horizontal = Math.round(16 * getResources().getDisplayMetrics().density);
        int vertical = Math.round(10 * getResources().getDisplayMetrics().density);
        input.setPadding(horizontal, vertical, horizontal, vertical);
        input.setMinHeight(Math.round(48 * getResources().getDisplayMetrics().density));
    }

    private void setSearchQuery(String query) {
        cancelInlineSearch();
        searchQuery = query;
        if (inlineSearch != null) { inlineSearch.query = query; inlineSearch.session = Session.generation(); }
        syncSearchInput();
        if (queueAdapter != null) {
            queueAdapter.setQuery(query);
            render();
        }
    }

    private void syncSearchInput() {
        if (searchInput == null || searchInput.getText().toString().equals(searchQuery)) return;
        changingSearchInput = true;
        try { searchInput.setText(searchQuery); searchInput.setSelection(searchInput.length()); }
        finally { changingSearchInput = false; }
        renderSearchSuggestions();
    }

    private void clearStaleArtistSearch() {
        if (inlineSearch != null && inlineSearch.session != -1 && inlineSearch.session != Session.generation()) {
            cancelInlineSearch();
            inlineSearch.query = "";
            inlineSearch.hints.clear();
            inlineSearch.session = Session.generation();
            searchRateLimited = false;
            if (searchInput != null) {
                searchQuery = "";
                syncSearchInput();
                renderSearchSuggestions();
            }
        }
        if (!volatileSearch || Session.generation() == volatileSearchSession) return;
        volatileSearch = false;
        volatileSearchSession = -1;
        searchQuery = "";
        offlineMode = false;
        suppressAutomaticLoad = true;
        actionMessage = R.string.audio_search_session_changed;
        if (queueAdapter != null) queueAdapter.setQuery("");
        if (catalog != null) catalog.clearSource();
        syncSearchInput();
    }

    @Nullable
    protected Player playbackPlayer() {
        return controller != null && controller.isConnected() ? controller : null;
    }

    protected void openPlayer() {
        AudioUi.openPlayer(requireContext());
    }

    private void playLibrary(int index, boolean shuffled) {
        synchronized (Session.class) {
        if ((offlineMode ? offlineItemsSession : catalog.getItemsSessionGeneration()) != Session.generation()) {
            clearStaleArtistSearch();
            actionMessage = R.string.audio_search_session_changed;
            render();
            return;
        }
        if (index < 0 || index >= libraryItems.size()) return;
        if (Boolean.FALSE.equals(libraryItems.get(index).mediaMetadata.isPlayable)) {
            actionMessage = R.string.audio_list_unavailable;
            render();
            return;
        }
        Player player = playbackPlayer();
        if (player == null) {
            connectionFailed = true;
            render();
            return;
        }
        // Only an explicit play action changes the service queue. Paging and refresh
        // leave an existing queue, position and pause state untouched.
        List<MediaItem> snapshot = new ArrayList<>(libraryItems);
        actionMessage = 0;
        player.setMediaItems(snapshot, index, 0);
        player.setShuffleModeEnabled(shuffled);
        player.prepare();
        player.play();
        openPlayer();
        }
    }

    @Override
    public void onStart() {
        super.onStart();
        if (!offlineMode && canSearchVk(searchQuery) && !searchRateLimited) {
            if (catalog.isSearch() && searchQuery.trim().equals(catalog.getQuery())) catalog.ensureLoaded();
            else scheduleInlineSearch(searchQuery.trim());
        }
        connectionFailed = false;
        final long connectionSession = Session.generation();
        ListenableFuture<MediaController> future = AudioPlayback.connect(requireContext(),
                new MediaController.Listener() {
                    @Override public void onDisconnected(@NonNull MediaController disconnected) {
                        if (controller == disconnected) {
                            disconnected.removeListener(playerListener);
                            controller = null;
                            connectionFailed = true;
                            render();
                        }
                    }
                });
        controllerFuture = future;
        future.addListener(() -> {
            if (controllerFuture != future) return;
            try {
                controller = future.get();
                controller.addListener(playerListener);
                showQueueNotice(connectionSession);
            } catch (ExecutionException | CancellationException ignored) {
                connectionFailed = true;
            } catch (InterruptedException ignored) {
                Thread.currentThread().interrupt();
                connectionFailed = true;
            }
            deliverLocalDocument();
            render();
        }, ContextCompat.getMainExecutor(requireContext()));
        render();
    }

    void showQueueNotice(long expectedSession) {
        if (!isAdded()) return;
        synchronized (Session.class) {
            Session.Snapshot current = Session.snapshot(requireContext());
            if (current.generation != expectedSession || current.token == null || current.token.isEmpty()
                    || current.userId == null || current.userId.isEmpty()) return;
            AudioQueueNotice.Notice notice = AudioQueueNotice.consume(requireContext(), current.userId);
            if (notice == null) return;
            StringBuilder message = new StringBuilder();
            if (notice.excluded > 0 || notice.unavailable > 0)
                message.append(getString(R.string.audio_queue_items_not_restored, notice.excluded, notice.unavailable));
            if (notice.localFileError) {
                if (message.length() > 0) message.append('\n');
                message.append(getString(R.string.audio_local_item_unavailable));
            }
            if (notice.failed) {
                if (message.length() > 0) message.append('\n');
                message.append(getString(R.string.audio_queue_state_failed));
            }
            if (message.length() > 0)
                android.widget.Toast.makeText(requireContext(), message.toString(), android.widget.Toast.LENGTH_LONG).show();
        }
    }

    @Override
    public void onResume() {
        super.onResume();
        if (offlineMode) render();
    }

    @Override
    public void onStop() {
        cancelInlineSearch();
        if (catalog != null) catalog.pauseSearch();
        if (controller != null) controller.removeListener(playerListener);
        controller = null;
        if (controllerFuture != null) {
            ListenableFuture<MediaController> future = controllerFuture;
            controllerFuture = null;
            MediaController.releaseFuture(future);
        }
        super.onStop();
    }

    @Override
    public void onSaveInstanceState(@NonNull Bundle state) {
        super.onSaveInstanceState(state);
        if (!volatileSearch) state.putString(SEARCH_QUERY, searchQuery);
        else state.remove(SEARCH_QUERY);
        state.putBoolean(VOLATILE_SEARCH, volatileSearch);
        state.putBoolean(SUPPRESS_AUTO_LOAD, suppressAutomaticLoad);
        if (volatileSearch) state.putLong(VOLATILE_SESSION, volatileSearchSession);
        state.putBoolean(OFFLINE_MODE, offlineMode);
    }

    @Override
    public void onDestroyView() {
        cancelInlineSearch();
        if (batchSelectionDialog != null) batchSelectionDialog.dismiss();
        batchSelectionDialog = null;
        if (batchProgressDialog != null) batchProgressDialog.dismiss();
        batchProgressDialog = null;
        searchInput = null;
        searchSuggestions = null;
        searchSuggestionsScroll = null;
        if (playlistDialog != null) playlistDialog.dismiss();
        playlistDialog = null;
        queueAdapter = null;
        list = null;
        refresh = null;
        shuffle = null;
        sourceLabel = null;
        styleBLibraryTab = null;
        styleBRecommendationsTab = null;
        styleBOfflineTab = null;
        styleBPlaylistsTab = null;
        styleBPlaylistHeader = null;
        styleBPlaylistDescription = null;
        styleBPlaylistPlay = null;
        status = null;
        empty = null;
        emptyState = null;
        messageRow = null;
        retry = null;
        loading = null;
        loadMore = null;
        super.onDestroyView();
    }

    @Override public void onDestroy() {
        Session.removeChangeListener(artistSessionUpdates);
        super.onDestroy();
    }

    private static Runnable weakRender(AudioFragment fragment) {
        java.lang.ref.WeakReference<AudioFragment> reference = new java.lang.ref.WeakReference<>(fragment);
        return () -> {
            AudioFragment current = reference.get();
            if (current != null && current.isAdded() && current.getView() != null) current.render();
        };
    }

    private void render() {
        if (queueAdapter == null || libraryState == null) return;
        libraryItems.clear();
        if (offlineMode) {
            long generation = Session.generation();
            List<MediaItem> cached = AudioOfflineCache.list(requireContext());
            offlineItemsSession = generation == Session.generation() ? generation : -1;
            if (offlineItemsSession >= 0) libraryItems.addAll(cached);
        } else {
            if (catalog.getItemsSessionGeneration() == Session.generation())
                AudioSources.rememberTracks(requireContext(), libraryState.items);
            for (VkAudioTrack track : libraryState.items) libraryItems.add(track.toMediaItem());
        }
        sourceLabel.setText(offlineMode ? getString(R.string.audio_offline_library)
                : catalog.isSearch() ? getString(R.string.audio_search_results, catalog.getQuery())
                : catalog.isPersonalRecommendations() ? getString(R.string.audio_personal_recommendations)
                : catalog.isRecommendations() ? getString(R.string.audio_similar_title)
                : catalog.getPlaylist() != null ? catalog.getPlaylist().title : getString(R.string.audio_list_my_audio));
        if (AppearanceSettings.isStyleB(requireContext())) {
            // Ordinary shortcuts label their sources; remote results and a chosen playlist need context.
            sourceLabel.setVisibility(!offlineMode && (catalog.getPlaylist() != null || catalog.isSearch()
                    || catalog.isRecommendations()) ? View.VISIBLE : View.GONE);
            updateStyleBSourceTabs();
            VkAudioPlaylist selectedPlaylist = !offlineMode ? catalog.getPlaylist() : null;
            if (styleBPlaylistHeader != null) {
                styleBPlaylistHeader.setVisibility(selectedPlaylist == null ? View.GONE : View.VISIBLE);
                if (selectedPlaylist != null && styleBPlaylistDescription != null) {
                    String description = selectedPlaylist.description;
                    styleBPlaylistDescription.setText(description == null ? "" : description);
                    styleBPlaylistDescription.setVisibility(description == null || description.trim().isEmpty()
                            ? View.GONE : View.VISIBLE);
                }
            }
        }
        Player player = playbackPlayer();
        MediaItem current = player == null ? null : player.getCurrentMediaItem();
        queueAdapter.submit(libraryItems, current == null ? null : current.mediaId);
        boolean noMatches = queueAdapter.getItemCount() == 0;
        boolean hasRows = !libraryItems.isEmpty();
        boolean shortQuery = !offlineMode && !searchQuery.trim().isEmpty() && !canSearchVk(searchQuery)
                && !libraryState.loading && !hasRows;
        boolean initialLoading = !shortQuery && !offlineMode && !hasRows && (libraryState.loading
                || !libraryState.loaded && libraryState.error == null);
        boolean hasPlayableRows = false;
        for (MediaItem item : libraryItems) {
            if (!Boolean.FALSE.equals(item.mediaMetadata.isPlayable)) hasPlayableRows = true;
        }
        if (styleBPlaylistPlay != null) {
            boolean canPlayPlaylist = player != null && hasPlayableRows;
            styleBPlaylistPlay.setText(libraryState.hasMore ? R.string.audio_style_b_playlist_play_loaded
                    : R.string.audio_style_b_playlist_play);
            styleBPlaylistPlay.setEnabled(canPlayPlaylist);
            styleBPlaylistPlay.setAlpha(canPlayPlaylist ? 1f : .45f);
        }
        int shuffleLabel = !offlineMode && libraryState.hasMore ? R.string.audio_list_shuffle_loaded : R.string.audio_list_shuffle_all;
        if (AppearanceSettings.isStyleB(requireContext())) {
            shuffle.setText("");
            shuffle.setContentDescription(getString(shuffleLabel));
        } else shuffle.setText(shuffleLabel);
        shuffle.setEnabled(player != null && hasPlayableRows);
        refresh.setRefreshing(!offlineMode && libraryState.loading && libraryState.refreshing && hasRows);
        loading.setVisibility(initialLoading ? View.VISIBLE : View.GONE);
        emptyState.setVisibility(noMatches && (offlineMode || libraryState.error == null) ? View.VISIBLE : View.GONE);
        empty.setText(shortQuery ? R.string.audio_search_minimum : initialLoading ? R.string.audio_list_loading
                : offlineMode ? R.string.audio_offline_empty
                : hasRows || !searchQuery.trim().isEmpty() || catalog.getPlaylist() != null
                        || catalog.isRecommendations() ? R.string.audio_list_no_results
                : libraryState.totalCount > 0 ? R.string.audio_list_empty_unavailable : R.string.audio_list_empty);
        list.setVisibility(noMatches ? View.GONE : View.VISIBLE);
        loadMore.setVisibility(!offlineMode && libraryState.loaded && libraryState.hasMore && !libraryState.loading && libraryState.error == null
                ? View.VISIBLE : View.GONE);
        retry.setVisibility(!offlineMode && libraryState.error != null && !libraryState.loading ? View.VISIBLE : View.GONE);
        int message = !offlineMode && libraryState.error != null ? errorMessage(libraryState.error)
                : actionMessage != 0 ? actionMessage
                : !offlineMode && libraryState.loading && hasRows && !libraryState.refreshing ? R.string.audio_list_loading
                : connectionFailed && player == null && hasRows ? R.string.audio_connection_failed : 0;
        if (message != 0) status.setText(message);
        messageRow.setVisibility(message != 0 ? View.VISIBLE : View.GONE);
    }

    private void showTrackActions(View anchor, VkAudioTrack track) {
        PopupMenu popup = new PopupMenu(audioTheme(), anchor);
        final long menuSession = Session.generation();
        final long rowsSession = catalog.getItemsSessionGeneration();
        final VkAudioPlaylist menuPlaylist = catalog.getPlaylist();
        boolean library = !catalog.isSearch() && !catalog.isRecommendations() && catalog.getPlaylist() == null;
        if (library) popup.getMenu().add(0, 1, 0, R.string.audio_remove_library);
        else popup.getMenu().add(0, 2, 0, R.string.audio_add_library);
        popup.getMenu().add(0, 3, 1, R.string.audio_add_playlist);
        popup.getMenu().add(0, 6, 2, R.string.audio_enqueue);
        if (catalog.getPlaylist() != null) popup.getMenu().add(0, 4, 2, R.string.audio_remove_playlist);
        popup.getMenu().add(0, 5, 3, R.string.audio_more_actions);
        popup.setOnMenuItemClickListener(item -> {
            synchronized (Session.class) {
            if (!trackIsCurrent(track, menuSession, rowsSession)) {
                showTrackSessionChanged();
                return true;
            }
            switch (item.getItemId()) {
                case 1:
                    new AlertDialog.Builder(audioTheme()).setMessage(R.string.audio_remove_library_confirm)
                            .setPositiveButton(R.string.audio_remove_library, (d, w) -> mutateLibrary(track, false, menuSession, rowsSession))
                            .setNegativeButton(android.R.string.cancel, null).show();
                    return true;
                case 2: mutateLibrary(track, true, menuSession, rowsSession); return true;
                case 3: showPlaylists(track); return true;
                case 4:
                    if (catalog.getPlaylist() == menuPlaylist)
                        mutatePlaylist(menuPlaylist, track, false, menuSession, rowsSession);
                    else showTrackSessionChanged();
                    return true;
                case 5:
                    if (!openTrackActionsIfCurrent(anchor, track, menuSession, rowsSession) && isAdded()) {
                        android.widget.Toast.makeText(requireContext(), R.string.audio_search_session_changed,
                                android.widget.Toast.LENGTH_SHORT).show();
                    }
                    return true;
                case 6:
                    AudioQueueEnqueuer.Result result = enqueueTrack(track, menuSession, rowsSession);
                    android.widget.Toast.makeText(requireContext(), enqueueMessage(result),
                            android.widget.Toast.LENGTH_SHORT).show();
                    return true;
                default: return false;
            }
            }
        });
        popup.show();
    }

    private boolean openTrackActionsIfCurrent(View anchor, VkAudioTrack track, long menuSession, long rowsSession) {
        synchronized (Session.class) {
            if (!trackIsCurrent(track, menuSession, rowsSession)) return false;
            AudioUi.showCatalogActions(requireActivity(), anchor, track.toMediaItem());
            return true;
        }
    }

    /** Called under Session.class; rows cannot be used with another session's credentials. */
    private boolean trackIsCurrent(VkAudioTrack track, long menuSession, long rowsSession) {
        if (!isAdded() || getView() == null || rowsSession < 0 || rowsSession != menuSession
                || Session.generation() != rowsSession || catalog.getItemsSessionGeneration() != rowsSession
                || !catalog.getCurrentState().items.contains(track)) return false;
        Session.Snapshot session = Session.snapshot(requireContext());
        return session.token != null && !session.token.isEmpty() && session.userId != null && !session.userId.isEmpty();
    }

    private void showTrackSessionChanged() {
        if (isAdded()) android.widget.Toast.makeText(requireContext(), R.string.audio_search_session_changed,
                android.widget.Toast.LENGTH_SHORT).show();
    }

    private AudioQueueEnqueuer.Result enqueueTrack(VkAudioTrack track, long menuSession, long rowsSession) {
        if (rowsSession != menuSession || catalog.getItemsSessionGeneration() != rowsSession
                || !catalog.getCurrentState().items.contains(track)) return AudioQueueEnqueuer.Result.SESSION_CHANGED;
        return AudioQueueEnqueuer.request(requireContext(), playbackPlayer(), track, menuSession);
    }

    private static int enqueueMessage(AudioQueueEnqueuer.Result result) {
        switch (result) {
            case REQUESTED: return R.string.audio_enqueue_requested;
            case REQUESTED_TEMPORARY: return R.string.audio_enqueue_temporary;
            case REQUESTED_PAUSED: return R.string.audio_enqueue_paused;
            case REQUESTED_TEMPORARY_PAUSED: return R.string.audio_enqueue_temporary_paused;
            case DUPLICATE: return R.string.audio_enqueue_duplicate;
            case FULL: return R.string.audio_enqueue_full;
            case UNAVAILABLE: return R.string.audio_enqueue_unavailable;
            case NO_PLAYER: return R.string.audio_enqueue_no_player;
            case SESSION_CHANGED: return R.string.audio_enqueue_session_changed;
            case PENDING: return R.string.audio_enqueue_pending;
            default: return R.string.audio_enqueue_unconfirmed;
        }
    }

    private void showPlaylists(@Nullable VkAudioTrack track) {
        if (actionPending || !isAdded() || getView() == null || (playlistDialog != null && playlistDialog.isShowing())) return;
        Context themed = audioTheme();
        LinearLayout container = new LinearLayout(themed);
        container.setOrientation(LinearLayout.VERTICAL);
        int pad = Math.round(16 * getResources().getDisplayMetrics().density);
        TextView stateText = new TextView(themed);
        stateText.setPadding(pad, pad, pad, pad / 2);
        stateText.setTextColor(com.vktea.ui.TeaColors.get(themed, R.color.almost_black));
        container.addView(stateText);
        ListView choices = new ListView(themed);
        choices.setId(R.id.audio_playlists_choices);
        boolean styleB = AppearanceSettings.isStyleB(requireContext());
        ArrayAdapter<String> adapter = new ArrayAdapter<>(themed,
                styleB ? R.layout.item_audio_playlist_style_b : android.R.layout.simple_list_item_1,
                android.R.id.text1, new ArrayList<>());
        adapter.setNotifyOnChange(false);
        choices.setAdapter(adapter);
        if (styleB) {
            choices.setDivider(null);
            choices.setBackgroundColor(0xFF17131D);
            choices.setClipToPadding(false);
        }
        int height = Math.min(Math.round(400 * getResources().getDisplayMetrics().density),
                Math.round(getResources().getDisplayMetrics().heightPixels * 0.45f));
        container.addView(choices, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, height));
        Button more = new Button(themed);
        more.setId(R.id.audio_playlists_more_button);
        container.addView(more, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        AlertDialog dialog = new AlertDialog.Builder(themed)
                .setTitle(track == null ? R.string.audio_playlists : R.string.audio_add_playlist)
                .setView(container)
                .setPositiveButton(R.string.audio_create_playlist, null)
                .setNegativeButton(android.R.string.cancel, null).create();
        final long pickerGeneration = Session.generation();
        final long pickerRowsSession = track == null ? -1 : catalog.getItemsSessionGeneration();
        VkAudioPlaylistPager pager = new VkAudioPlaylistPager(catalog::getPlaylistsPage, Session::generation, state -> {
            int first = choices.getFirstVisiblePosition();
            View firstChild = choices.getChildAt(0);
            int top = firstChild == null ? 0 : firstChild.getTop();
            adapter.clear();
            for (VkAudioPlaylist row : state.items) adapter.add(row.title);
            adapter.notifyDataSetChanged();
            if (!state.items.isEmpty()) choices.setSelectionFromTop(Math.min(first, state.items.size() - 1), top);
            int status = state.sessionChanged ? R.string.audio_playlists_session_changed
                    : state.loading ? R.string.audio_list_loading
                    : state.error != null ? errorMessage(state.error)
                    : state.items.isEmpty() && !state.hasMore ? R.string.audio_playlists_empty : 0;
            stateText.setVisibility(status == 0 ? View.GONE : View.VISIBLE);
            if (status != 0) stateText.setText(status);
            more.setVisibility(state.hasMore && !state.sessionChanged ? View.VISIBLE : View.GONE);
            more.setEnabled(!state.loading);
            more.setText(state.error == null ? R.string.audio_playlists_more : R.string.audio_playlists_retry);
            if (dialog.getButton(AlertDialog.BUTTON_POSITIVE) != null)
                dialog.getButton(AlertDialog.BUTTON_POSITIVE).setEnabled(!state.sessionChanged);
        });
        Runnable sessionChanged = () -> {
            if (!pager.isCurrentSession() || Session.generation() != pickerGeneration) pager.invalidateSession();
        };
        choices.setOnItemClickListener((parent, view, position, id) -> {
            // Session.save/clear use this same lock; do not resolve the mutation's
            // credentials in a different account after the selection check.
            synchronized (Session.class) {
                if (!pager.isCurrentSession() || Session.generation() != pickerGeneration) { pager.invalidateSession(); return; }
                List<VkAudioPlaylist> rows = pager.state().items;
                if (position < 0 || position >= rows.size()) return;
                VkAudioPlaylist selected = rows.get(position);
                dialog.dismiss();
                if (track != null) mutatePlaylist(selected, track, true, pickerGeneration, pickerRowsSession);
                else {
                    suppressAutomaticLoad = false;
                    actionMessage = 0;
                    volatileSearch = false;
                    volatileSearchSession = -1;
                    offlineMode = false;
                    setSearchQuery("");
                    catalog.showPlaylist(selected);
                    list.scrollToPosition(0);
                }
            }
        });
        more.setOnClickListener(v -> pager.loadNext());
        dialog.setOnDismissListener(ignored -> {
            Session.removeChangeListener(sessionChanged);
            pager.close();
            if (playlistDialog == dialog) playlistDialog = null;
        });
        playlistDialog = dialog;
        Session.addChangeListener(sessionChanged);
        dialog.show();
        dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener(v -> {
            if (!pager.isCurrentSession() || Session.generation() != pickerGeneration) { pager.invalidateSession(); return; }
            dialog.dismiss();
            createPlaylist(pickerGeneration);
        });
        if (Session.generation() != pickerGeneration) pager.invalidateSession(); else pager.loadNext();
    }

    private void createPlaylist(long pickerGeneration) {
        EditText input = new EditText(audioTheme());
        input.setSingleLine(true);
        styleAudioInput(input);
        new AlertDialog.Builder(audioTheme()).setTitle(R.string.audio_create_playlist).setView(input)
                .setPositiveButton(R.string.audio_create_playlist, (dialog, which) -> {
                    String title = input.getText().toString().trim();
                    synchronized (Session.class) {
                        if (Session.generation() != pickerGeneration) {
                            android.widget.Toast.makeText(requireContext(), R.string.audio_playlists_session_changed,
                                    android.widget.Toast.LENGTH_LONG).show();
                            return;
                        }
                        if (title.isEmpty() || actionPending) return;
                        actionPending = true;
                        catalog.createPlaylist(title, mutationCallback(false));
                    }
                }).setNegativeButton(android.R.string.cancel, null).show();
    }

    private boolean isCurrentOwnPlaylist(VkAudioPlaylist selected) {
        VkAudioPlaylist current = catalog.getPlaylist();
        return isAdded() && getView() != null && !offlineMode && selected != null && current == selected
                && Long.toString(selected.ownerId).equals(Session.getUserId(requireContext()));
    }

    private boolean canRenamePlaylist(VkAudioPlaylist selected) {
        return isCurrentOwnPlaylist(selected) && !Boolean.FALSE.equals(selected.canEdit);
    }

    private boolean canDeletePlaylist(VkAudioPlaylist selected) {
        return isCurrentOwnPlaylist(selected) && !Boolean.FALSE.equals(selected.canDelete);
    }

    private void renamePlaylist(VkAudioPlaylist selected) {
        if (actionPending || catalog.isPlaylistMutationPending() || !canRenamePlaylist(selected)) return;
        EditText input = new EditText(audioTheme());
        input.setSingleLine(true);
        styleAudioInput(input);
        input.setFilters(new InputFilter[]{new InputFilter.LengthFilter(255)});
        input.setText(selected.title);
        input.setSelection(input.length());
        AlertDialog dialog = new AlertDialog.Builder(audioTheme()).setTitle(R.string.audio_playlist_rename)
                .setView(input).setPositiveButton(R.string.audio_playlist_save, null)
                .setNegativeButton(android.R.string.cancel, null).create();
        dialog.setOnShowListener(ignored -> dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener(v -> {
            String title = input.getText().toString().trim();
            if (title.isEmpty()) {
                input.setError(getString(R.string.audio_playlist_title_required));
                return;
            }
            if (actionPending || catalog.isPlaylistMutationPending() || !canRenamePlaylist(selected)) return;
            if (!title.equals(selected.title)) {
                catalog.renamePlaylist(selected, title);
            }
            dialog.dismiss();
        }));
        playlistDialog = dialog;
        dialog.show();
    }

    private void confirmDeletePlaylist(VkAudioPlaylist selected) {
        if (actionPending || catalog.isPlaylistMutationPending() || !canDeletePlaylist(selected)) return;
        playlistDialog = new AlertDialog.Builder(audioTheme())
                .setTitle(R.string.audio_playlist_delete)
                .setMessage(getString(R.string.audio_playlist_delete_confirm, selected.title))
                .setPositiveButton(R.string.audio_playlist_delete, (dialog, which) -> {
                    if (actionPending || catalog.isPlaylistMutationPending() || !canDeletePlaylist(selected)) return;
                    catalog.deletePlaylist(selected);
                }).setNegativeButton(android.R.string.cancel, null).show();
    }

    private void mutateLibrary(VkAudioTrack track, boolean add, long menuSession, long rowsSession) {
        synchronized (Session.class) {
            if (!trackIsCurrent(track, menuSession, rowsSession)) { showTrackSessionChanged(); return; }
            if (actionPending) return;
            actionPending = true;
            catalog.changeLibrary(track, add, mutationCallback(!add));
        }
    }

    private void mutatePlaylist(VkAudioPlaylist playlist, VkAudioTrack track, boolean add,
                                long menuSession, long rowsSession) {
        synchronized (Session.class) {
            if (!trackIsCurrent(track, menuSession, rowsSession)) { showTrackSessionChanged(); return; }
            if (actionPending || playlist == null) return;
            actionPending = true;
            catalog.changePlaylist(playlist, track, add, mutationCallback(!add));
        }
    }

    private VkAudioRepository.Callback<Boolean> mutationCallback(boolean refreshAfter) {
        return new VkAudioRepository.Callback<Boolean>() {
            @Override public void onSuccess(Boolean result) {
                actionPending = false;
                if (!isAdded() || getView() == null) return;
                android.widget.Toast.makeText(requireContext(), R.string.audio_change_success, android.widget.Toast.LENGTH_SHORT).show();
                if (refreshAfter) catalog.refresh();
            }
            @Override public void onError(VkAudioError error) { actionFailed(error); }
        };
    }

    private void actionFailed(VkAudioError error) {
        actionPending = false;
        if (!isAdded() || getView() == null) return;
        android.widget.Toast.makeText(requireContext(), errorMessage(error), android.widget.Toast.LENGTH_LONG).show();
    }

    private static int errorMessage(VkAudioError error) {
        switch (error.kind) {
            case AUTH_REQUIRED: return R.string.audio_list_error_auth;
            case ACCESS_DENIED: return R.string.audio_list_error_access;
            case RATE_LIMITED: return R.string.audio_list_error_limit;
            case NETWORK: return R.string.audio_list_error_network;
            case MALFORMED_RESPONSE: return R.string.audio_list_error_response;
            case PLAYLIST_VISIBILITY_UNKNOWN: return R.string.audio_playlist_visibility_unknown;
            default: return R.string.audio_list_error_generic;
        }
    }
}
