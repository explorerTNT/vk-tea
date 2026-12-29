package com.vktea.feed;

import android.content.Context;
import android.os.Bundle;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;

import android.widget.ImageView;
 import android.widget.TextView;
 import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.fragment.app.Fragment;
import androidx.recyclerview.widget.LinearLayoutManager;
import androidx.recyclerview.widget.RecyclerView;
import androidx.swiperefreshlayout.widget.SwipeRefreshLayout;

import com.vktea.R;
import com.vktea.api.VKApi;
import com.vktea.auth.Session;

import org.json.JSONArray;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

public class NewsFeedFragment extends Fragment {

    private static final int PAGE_SIZE = 20;
    /** Подряд пустые страницы старше окна, после которых лента считается прочитанной. */
    private static final int MAX_EMPTY_TAIL_PAGES = 2;
    /** Отметка в сохранённой копии ленты: копия хранит популярный блок. */
    private static final String WINDOW_MARKER = "_tea_window_start";
    /** Не null в ленте по хэштегу: та же разметка записи, но поиск, без популярных и историй. */
    private String tagQuery;

    /** Лента записей по хэштегу из newsfeed.search. */
    public static NewsFeedFragment forTag(String tag) {
        Bundle args = new Bundle();
        args.putString("tag", tag);
        NewsFeedFragment fragment = new NewsFeedFragment();
        fragment.setArguments(args);
        return fragment;
    }

    public static NewsFeedFragment newInstance(long listId, boolean sortRecent) {
        Bundle args = new Bundle();
        args.putLong("list_id", listId);
        args.putBoolean("sort_recent", sortRecent);
        NewsFeedFragment fragment = new NewsFeedFragment();
        fragment.setArguments(args);
        return fragment;
    }

    public static NewsFeedFragment newInstance(long listId) {
        return newInstance(listId, false);
    }

    private FeedAdapter adapter;
    private SwipeRefreshLayout refresh;
    private RecyclerView list;
    private boolean loading;
    private String nextFrom = "";
    private long listId;
    private boolean sortRecent = false;
    private long newestDate = 0;
    private long lastCheckTime = 0;
    private TextView newPostsButton;
    private TextView cacheStatus;
    private boolean showingCache;
    private RecyclerView storiesRow;
    private final List<Story> stories = new ArrayList<>();
    private final Runnable sessionCheck = this::refreshSessionIfChanged;
    private long displayedSessionGeneration;
    private int feedRequestGeneration;
    private int storiesRequestGeneration;
    private boolean feedStarted;

    // Популярный блок: первый экран ленты без сортировки по дате.
    private boolean blockShown;
    private long windowStart;
    private long windowEnd;
    /** Популярный блок не удалось получить, лента идёт в порядке VK до следующего обновления. */
    private boolean plainFeed;
    private int emptyTailPages;
    private boolean tailEnded;
    /** Записи, которые уже стоят в списке, чтобы не показывать их второй раз ниже блока. */
    private final Set<String> shown = new HashSet<>();
    private FeedRanker.Seen seen;

    // Accessed only from main-thread feed callbacks and cache delivery.
    private static final class FeedRequestState { boolean appliedLive; boolean failed; }

    static class Story {
        final String name;
        final String avatar;
        final String link;
        /** Владелец в ленте историй: по нему открывается просмотрщик и гаснет кольцо. */
        com.vktea.stories.StoryModels.Owner owner;
        boolean seen;

        Story(String name, String avatar, String link) {
            this(name, avatar, link, null, false);
        }

        Story(String name, String avatar, String link, com.vktea.stories.StoryModels.Owner owner, boolean seen) {
            this.name = name;
            this.avatar = avatar;
            this.link = link;
            this.owner = owner;
            this.seen = seen;
        }
    }

    /** Истории всех владельцев целиком: их показывает просмотрщик, а не только первый снимок. */
    private com.vktea.stories.StoryModels.StoryFeed storyFeed;

    @Override public void onResume() {
        super.onResume();
        // После просмотрщика кольца погаснут: владелец сам помнит, что его уже смотрели.
        if (storyFeed != null && storiesRow != null && storiesRow.getAdapter() != null) {
            for (Story story : stories) story.seen = story.owner == null || story.owner.viewed();
            storiesRow.getAdapter().notifyDataSetChanged();
        }
    }

    @Nullable
    @Override
    public View onCreateView(@NonNull LayoutInflater inflater, @Nullable ViewGroup container, @Nullable Bundle savedInstanceState) {
        return inflater.inflate(R.layout.fragment_news, container, false);
    }

    @Override
    public void onViewCreated(@NonNull View view, @Nullable Bundle savedInstanceState) {
        super.onViewCreated(view, savedInstanceState);
        displayedSessionGeneration = Session.generation();
        listId = requireArguments().getLong("list_id", 0);
        sortRecent = requireArguments().getBoolean("sort_recent", false);
        tagQuery = requireArguments().getString("tag");
        refresh = view.findViewById(R.id.feed_refresh);
        newPostsButton = view.findViewById(R.id.feed_new_posts);
        ClassicPostCard.newPostsPill(newPostsButton);
        cacheStatus = view.findViewById(R.id.feed_cache_status);
        storiesRow = view.findViewById(R.id.stories_row);
        if (com.vktea.ui.AppearanceSettings.isStyleB(requireContext())) {
            storiesRow.setBackgroundColor(com.vktea.ui.TeaColors.get(requireContext(), R.color.page_background));
            view.findViewById(R.id.news_action_panel).setVisibility(View.GONE);
            if (getActivity() instanceof com.vktea.MainActivity) {
                ViewGroup content = (ViewGroup) storiesRow.getParent();
                com.google.android.material.tabs.TabLayout navigation = createStyleBNavigation(requireContext(), destination -> {
                    if (getActivity() instanceof com.vktea.MainActivity)
                        ((com.vktea.MainActivity) getActivity()).onMenuClick(new com.vktea.menu.MenuEntry(destination, 0, 0));
                });
                content.addView(navigation, content.indexOfChild(storiesRow), new android.widget.LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT, Math.round(48 * getResources().getDisplayMetrics().density)));
            }
        } else {
            // Классика: полоса историй высотой 108dp, как в Coffee.
            ViewGroup.LayoutParams rowParams = storiesRow.getLayoutParams();
            rowParams.height = Math.round(108 * getResources().getDisplayMetrics().density);
            storiesRow.setLayoutParams(rowParams);
        }

        list = view.findViewById(R.id.feed_list);
        list.setLayoutManager(new LinearLayoutManager(requireContext()));
        adapter = new FeedAdapter(new FeedAdapter.Listener() {
            @Override
            public void onAuthorClick(long sourceId) {
                if (getActivity() instanceof com.vktea.MainActivity) {
                    ((com.vktea.MainActivity) getActivity()).openFragment(
                            com.vktea.feed.ProfileFragment.newInstance(sourceId), R.string.profile_title);
                }
            }

            @Override
            public void onPostShown(Post post) {
                String id = FeedSeen.id(post);
                if (id != null && !seenPosts().seen(id)) seenPosts().mark(id);
            }
        });
        list.setAdapter(adapter);
        ClassicPostCard.prepareList(list);
        com.vktea.util.RecyclerSteady.steady(list);

        newPostsButton.setOnClickListener(v -> {
            newPostsButton.setVisibility(View.GONE);
            resetToTop();
            refresh.setRefreshing(true);
            load();
        });

        refresh.setOnRefreshListener(() -> {
            resetToTop();
            load();
        });
        list.addOnScrollListener(new RecyclerView.OnScrollListener() {
            @Override
            public void onScrolled(@NonNull RecyclerView rv, int dx, int dy) {
                if (dy <= 0 || loading || showingCache || tailEnded) {
                    return;
                }
                LinearLayoutManager lm = (LinearLayoutManager) rv.getLayoutManager();
                if (lm != null && lm.findLastVisibleItemPosition() >= adapter.getItemCount() - 5) {
                    loading = true;
                    load();
                }
            }

            @Override
            public void onScrollStateChanged(@NonNull RecyclerView rv, int state) {
                if (state != RecyclerView.SCROLL_STATE_IDLE) {
                    return;
                }
                LinearLayoutManager lm = (LinearLayoutManager) rv.getLayoutManager();
                if (lm != null && lm.findFirstVisibleItemPosition() == 0
                        && !loading && newestDate > 0
                        && System.currentTimeMillis() - lastCheckTime > 30000) {
                    if (tagQuery == null) checkNewPosts();
                }
            }
        });

        refresh.setRefreshing(true);
        load();
        if (tagQuery == null) loadStories();
    }

    static com.google.android.material.tabs.TabLayout createStyleBNavigation(
            Context context, java.util.function.IntConsumer navigate) {
        com.google.android.material.tabs.TabLayout tabs = new com.google.android.material.tabs.TabLayout(context);
        int[] labels = {R.string.style_b_nav_feed, R.string.style_b_nav_video,
                R.string.style_b_nav_music, R.string.style_b_nav_groups};
        int[] destinations = {R.id.menu_news, R.id.menu_videos, R.id.menu_audios, R.id.menu_groups};
        for (int label : labels) tabs.addTab(tabs.newTab().setText(label));
        com.vktea.ui.StyleBCards.tabs(tabs);
        tabs.addOnTabSelectedListener(new com.google.android.material.tabs.TabLayout.OnTabSelectedListener() {
            @Override public void onTabSelected(com.google.android.material.tabs.TabLayout.Tab tab) {
                int position = tab.getPosition();
                if (position > 0 && position < destinations.length) navigate.accept(destinations[position]);
            }
            @Override public void onTabUnselected(com.google.android.material.tabs.TabLayout.Tab tab) { }
            @Override public void onTabReselected(com.google.android.material.tabs.TabLayout.Tab tab) { }
        });
        return tabs;
    }

    @Override public void onStart() {
        super.onStart();
        feedStarted = true;
        Session.addChangeListener(sessionCheck);
        refreshSessionIfChanged();
    }

    @Override public void onStop() {
        feedStarted = false;
        Session.removeChangeListener(sessionCheck);
        super.onStop();
    }

    @Override public void onDestroyView() {
        ++feedRequestGeneration;
        ++storiesRequestGeneration;
        super.onDestroyView();
    }

    private void refreshSessionIfChanged() {
        if (!feedStarted || !isAdded() || getView() == null) return;
        Session.Snapshot current = Session.snapshot(requireContext());
        if (current.generation == displayedSessionGeneration) return;
        displayedSessionGeneration = current.generation;
        ++feedRequestGeneration;
        ++storiesRequestGeneration;
        loading = false;
        resetToTop();
        newestDate = 0;
        lastCheckTime = 0;
        wipe();
        showingCache = false;
        cacheStatus.setVisibility(View.GONE);
        stories.clear();
        storiesRow.setAdapter(null);
        com.vktea.util.RecyclerSteady.steady(storiesRow);
        storiesRow.setVisibility(View.GONE);
        newPostsButton.setVisibility(View.GONE);
        refresh.setRefreshing(false);
        if (current.token != null && !current.token.isEmpty()) {
            refresh.setRefreshing(true);
            load();
            if (tagQuery == null) loadStories();
        }
    }

    /** Поиск по хэштегу возвращает тот же список записей, что и лента, поэтому экран используется тот же. */
    protected String feedMethod() { return tagQuery != null ? "newsfeed.search" : "newsfeed.get"; }

    protected void requestFeed(String params, VKApi.Callback callback) {
        VKApi.get(requireContext(), feedMethod(), params, callback);
    }

    protected void requestStories(VKApi.Callback callback) {
        VKApi.get(requireContext(), "stories.get", "extended=1", callback);
    }

    private void checkNewPosts() {
        lastCheckTime = System.currentTimeMillis();
        final long sessionGeneration = Session.generation();
        String params = "filters=post,photo&count=10&start_time=" + newestDate
                + (listId != 0 ? "&list_id=" + listId : "");
        requestFeed(params, new VKApi.Callback() {
            @Override
            public void success(JSONObject response) {
                if (sessionGeneration != Session.generation()) return;
                try {
                    int n = response.getJSONObject("response").getJSONArray("items").length();
                    if (n > 0 && isAdded()) {
                        newPostsButton.setText(ClassicPostCard.classic(requireContext())
                                ? getResources().getQuantityString(R.plurals.new_posts_pill, n, n)
                                : String.format(getString(R.string.new_posts_fmt), n));
                        newPostsButton.setVisibility(View.VISIBLE);
                    }
                } catch (Exception ignored) {
                }
            }

            @Override
            public void error(Exception e) {
            }
        });
    }

    private void loadStories() {
        final int request = ++storiesRequestGeneration;
        final long sessionGeneration = Session.generation();
        requestStories(new VKApi.Callback() {
            @Override
            public void success(JSONObject response) {
                if (!isAdded() || getView() == null || request != storiesRequestGeneration
                        || sessionGeneration != Session.generation()) return;
                try {
                    stories.clear();
                    JSONObject data = response.getJSONObject("response");
                    stories.addAll(parseStories(data));
                    try {
                        storyFeed = com.vktea.stories.StoriesParser.parse(response);
                    } catch (Exception parserFailure) {
                        // Родной просмотрщик не обязателен: без него полоса откроет истории в WebView.
                        com.vktea.util.AppLog.log("stories", "parser failed: " + parserFailure);
                        storyFeed = null;
                    }
                    if (storyFeed != null && !storyFeed.isEmpty()) {
                        stories.clear();
                        for (com.vktea.stories.StoryModels.Owner owner : storyFeed.owners) {
                            if (!owner.hasStories()) continue;
                            stories.add(new Story(owner.name, owner.photo, owner.stories.get(0).link(),
                                    owner, owner.viewed()));
                        }
                    }
                    com.vktea.util.AppLog.log("stories", "owners=" + (storyFeed == null ? -1 : storyFeed.owners.size())
                            + " strip=" + stories.size());
                    storiesRow.setVisibility(stories.isEmpty() ? View.GONE : View.VISIBLE);
                    if (!stories.isEmpty() && isAdded()) {
                        storiesRow.setVisibility(View.VISIBLE);
                        storiesRow.setLayoutManager(
                                new LinearLayoutManager(requireContext(), LinearLayoutManager.HORIZONTAL, false));
                        storiesRow.setAdapter(new StoriesAdapter());
                        com.vktea.util.RecyclerSteady.steady(storiesRow);
                    }
                } catch (Exception failure) {
                    com.vktea.util.AppLog.log("stories", "load failed: " + failure);
                }
            }

            @Override
            public void error(Exception e) {
            }
        });
    }

    static List<Story> parseStories(JSONObject data) throws Exception {
        List<Story> parsed = new ArrayList<>();
        JSONArray items = data == null ? null : data.optJSONArray("items");
        if (items == null) return parsed;
        Map<Long, Source> sources = parseSources(data);
        for (int i = 0; i < items.length(); i++) {
            JSONObject owner = items.optJSONObject(i);
            JSONArray entries = owner == null ? null : owner.optJSONArray("stories");
            JSONObject first = entries == null ? null : entries.optJSONObject(0);
            if (first == null) continue;
            long ownerId = first.optLong("owner_id"), storyId = first.optLong("id");
            if (ownerId == 0 || storyId <= 0) continue;
            Source source = sources.get(ownerId);
            String name = source == null ? (owner.optBoolean("is_group") ? owner.optString("name", "")
                    : (owner.optString("first_name", "") + " " + owner.optString("last_name", "")).trim()) : source.name.trim();
            String avatar = source == null ? owner.optString("photo_100", "") : source.photo;
            parsed.add(new Story(name == null ? "" : name, avatar == null ? "" : avatar,
                    "https://m.vk.com/story" + ownerId + "_" + storyId));
        }
        return parsed;
    }

    class StoriesAdapter extends RecyclerView.Adapter<StoriesAdapter.Holder> {

        @NonNull
        @Override
        public Holder onCreateViewHolder(@NonNull ViewGroup parent, int viewType) {
            return new Holder(LayoutInflater.from(parent.getContext())
                    .inflate(com.vktea.ui.AppearanceSettings.isStyleB(parent.getContext())
                            ? R.layout.item_story_style_b : R.layout.item_story, parent, false));
        }

        @Override
        public void onBindViewHolder(@NonNull Holder holder, int position) {
            Story story = stories.get(position);
            String name = story.name.trim().isEmpty() ? holder.itemView.getContext().getString(R.string.feed_b_story_unknown) : story.name.trim();
            holder.name.setText(name);
            if (ClassicPostCard.classic(holder.itemView.getContext())) {
                // В Coffee подпись непросмотренной истории синяя и полужирная, просмотренной серая;
                // у людей показывается только имя.
                boolean keepFullName = story.owner == null || story.owner.group();
                holder.name.setText(keepFullName ? name : name.split(" ")[0]);
                holder.name.setTextColor(androidx.core.content.ContextCompat.getColor(
                        holder.itemView.getContext(), story.seen ? R.color.story_name_seen : R.color.story_name_unseen));
                holder.name.setTypeface(story.seen ? android.graphics.Typeface.DEFAULT
                        : android.graphics.Typeface.create("sans-serif-medium", android.graphics.Typeface.NORMAL));
            }
            holder.itemView.setContentDescription(holder.itemView.getContext().getString(R.string.feed_b_story_description, name));
            com.vktea.msg.MessageAvatars.bind(holder.avatar, story.avatar, false);
            holder.avatar.setBackgroundResource(story.seen
                    ? R.drawable.bg_story_ring_seen : R.drawable.bg_story_ring);
            holder.itemView.setOnClickListener(v -> {
                if (storyFeed != null && story.owner != null) {
                    com.vktea.stories.StoryViewerActivity.open(v.getContext(), storyFeed, story.owner.id);
                    return;
                }
                android.content.Intent intent = new android.content.Intent(v.getContext(),
                        com.vktea.auth.AuthWebViewActivity.class);
                intent.setData(android.net.Uri.parse(story.link));
                v.getContext().startActivity(intent);
            });
        }

        @Override public void onViewRecycled(@NonNull Holder holder) {
            com.vktea.msg.MessageAvatars.clear(holder.avatar);
            holder.itemView.setOnClickListener(null);
            super.onViewRecycled(holder);
        }

        @Override
        public int getItemCount() {
            return stories.size();
        }

        class Holder extends RecyclerView.ViewHolder {
            final ImageView avatar;
            final TextView name;

            Holder(@NonNull View itemView) {
                super(itemView);
                avatar = itemView.findViewById(R.id.story_avatar);
                name = itemView.findViewById(R.id.story_name);
            }
        }
    }

    public void setSortRecent(boolean recent) {
        boolean changed = sortRecent != recent;
        sortRecent = recent;
        resetToTop();
        if (changed && adapter != null) {
            wipe();
            showingCache = false;
            cacheStatus.setVisibility(View.GONE);
        }
        if (refresh != null) {
            refresh.setRefreshing(true);
        }
        load();
    }

    public boolean isSortRecent() {
        return sortRecent;
    }

    private void load() {
        load(false);
    }

    /** @param afterFailure повтор после отказа популярного блока: копия остаётся с пометкой о сбое. */
    private void load(boolean afterFailure) {
        loading = true;
        final int request = ++feedRequestGeneration;
        final Session.Snapshot session = Session.snapshot(requireContext());
        final String page = nextFrom;
        final long requestList = listId;
        final boolean requestSort = sortRecent;
        final long pinEpoch = com.vktea.pin.PinGuard.operationEpoch();
        final FeedRequestState state = new FeedRequestState();
        if (afterFailure) state.failed = true;
        if (page.isEmpty() && adapter.getItemCount() == 0) {
            loadCache(session, pinEpoch, request, requestList, requestSort, state);
        } else if (page.isEmpty() && showingCache) {
            cacheStatus.setText(R.string.feed_saved_updating);
        }
        // Первый экран ленты без сортировки по дате - популярные записи за последние дни,
        // дальше записи старше этого окна в порядке VK.
        final boolean popular = !requestSort && !plainFeed && tagQuery == null;
        final boolean block = popular && !blockShown && page.isEmpty();
        final boolean tail = popular && blockShown;
        final long blockEnd = System.currentTimeMillis() / 1000;
        if (block) {
            windowEnd = blockEnd;
            windowStart = blockEnd - FeedRanker.WINDOW_SECONDS;
        }
        StringBuilder query;
        if (tagQuery != null) {
            // Поиск по хэштегу: те же записи, но из newsfeed.search, страницами по start_from.
            query = new StringBuilder("extended=1&count=").append(PAGE_SIZE).append("&q=")
                    .append(android.net.Uri.encode(tagQuery));
        } else {
            query = new StringBuilder("filters=post,photo&count=")
                    .append(block ? FeedRanker.BLOCK_SIZE : PAGE_SIZE).append("&max_photos=1&photo_sizes=1");
            if (listId != 0) query.append("&list_id=").append(listId);
            if (block) query.append("&start_time=").append(windowStart).append("&end_time=").append(windowEnd);
            else if (tail) query.append("&end_time=").append(windowStart);
        }
        if (!page.isEmpty()) query.append("&start_from=").append(page);
        final boolean requestBlock = block;
        final boolean requestTail = tail;
        requestFeed(query.toString(),
                new VKApi.Callback() {
                    @Override
                    public void success(JSONObject response) {
                        if (!currentFeedRequest(request, session.generation)) return;
                        try {
                            JSONObject data = response.getJSONObject("response");
                            nextFrom = data.optString("next_from", "");
                            Map<Long, Source> sources = parseSources(data);
                            List<Post> posts = new ArrayList<>();
                            List<Integer> origins = new ArrayList<>();
                            JSONArray items = data.getJSONArray("items");
                            long pageNewestDate = 0;
                            for (int i = 0; i < items.length(); i++) {
                                JSONObject raw = items.getJSONObject(i);
                                // newsfeed.search отдаёт записи стены с owner_id, а лента ждёт source_id.
                                if (!raw.has("source_id") && raw.has("owner_id")) raw.put("source_id", raw.optLong("owner_id"));
                                Post post = parsePost(raw, sources);
                                if (post != null) {
                                    posts.add(post);
                                    origins.add(i);
                                    pageNewestDate = Math.max(pageNewestDate, post.date);
                                }
                            }
                            if (tagQuery != null) android.util.Log.d("VKTea", "feed tag " + items.length()
                                    + " items, " + posts.size() + " parsed");
                            if (requestBlock) {
                                showBlock(data, items, origins, posts, blockEnd);
                                state.appliedLive = true;
                                saveCache(response, session, pinEpoch, requestList, requestSort);
                            } else if (requestTail) {
                                appendTail(posts);
                                state.appliedLive = true;
                            } else {
                                newestDate = page.isEmpty() ? pageNewestDate : Math.max(newestDate, pageNewestDate);
                                if (sortRecent && !refresh.isRefreshing()) {
                                    java.util.Collections.sort(posts, (a, b) -> Long.compare(b.date, a.date));
                                }
                                if (refresh.isRefreshing() || (page.isEmpty() && showingCache)) {
                                    wipe();
                                    if (sortRecent) {
                                        java.util.Collections.sort(posts, (a, b) -> Long.compare(b.date, a.date));
                                    }
                                }
                                adapter.addAll(posts);
                                remember(posts);
                                state.appliedLive = true;
                                if (page.isEmpty()) saveCache(response, session, pinEpoch, requestList, requestSort);
                            }
                            showingCache = false;
                            cacheStatus.setVisibility(View.GONE);
                        } catch (Exception ignored) {
                            state.failed = true;
                            if (tagQuery != null) android.util.Log.d("VKTea", "feed tag parse failed: " + ignored);
                            if (showingCache) cacheStatus.setText(R.string.feed_saved_copy);
                        }
                        loading = false;
                        refresh.setRefreshing(false);
                        if ((requestBlock || requestTail) && !showingCache) fillIfShort();
                    }

                    @Override
                    public void error(Exception e) {
                        if (!currentFeedRequest(request, session.generation)) return;
                        if (tagQuery != null) android.util.Log.d("VKTea", "feed tag request failed: " + e);
                        if (requestBlock && !(e instanceof VKApi.SessionChangedException)) {
                            // Без популярного блока лента остаётся обычной до следующего обновления.
                            plainFeed = true;
                            state.failed = true;
                            if (showingCache) cacheStatus.setText(R.string.feed_saved_copy);
                            loading = false;
                            load(true);
                            return;
                        }
                        loading = false;
                        refresh.setRefreshing(false);
                        state.failed = true;
                        if (e instanceof VKApi.SessionChangedException) state.appliedLive = true;
                        if (showingCache) cacheStatus.setText(R.string.feed_saved_copy);
                    }
                });
    }

    /** Популярный блок: записи в порядке показа, дальше лента идёт старше окна. */
    private void showBlock(JSONObject data, JSONArray items, List<Integer> origins, List<Post> posts, long blockEnd)
            throws Exception {
        int[] order = FeedRanker.order(posts, blockEnd, seenPosts());
        List<Post> popular = new ArrayList<>();
        JSONArray ranked = new JSONArray();
        for (int index : order) {
            popular.add(posts.get(index));
            ranked.put(items.get(origins.get(index)));
        }
        newestDate = blockEnd;
        nextFrom = "";
        blockShown = true;
        emptyTailPages = 0;
        tailEnded = false;
        wipe();
        adapter.addAll(popular);
        remember(popular);
        // Сохранённая копия хранит блок уже в порядке показа, чтобы он не перестраивался при повороте.
        data.put("items", ranked);
        data.put("next_from", "");
        data.put(WINDOW_MARKER, windowStart);
    }

    /** Записи старше окна идут в порядке VK; показанные и попавшие в окно пропускаются. */
    private void appendTail(List<Post> posts) {
        List<Post> fresh = new ArrayList<>();
        for (Post post : posts) {
            String id = FeedSeen.id(post);
            if (post.date >= windowStart || (id != null && shown.contains(id))) continue;
            fresh.add(post);
        }
        emptyTailPages = fresh.isEmpty() ? emptyTailPages + 1 : 0;
        if (emptyTailPages >= MAX_EMPTY_TAIL_PAGES) tailEnded = true;
        adapter.addAll(fresh);
        remember(fresh);
    }

    private void remember(List<Post> posts) {
        for (Post post : posts) {
            String id = FeedSeen.id(post);
            if (id != null) shown.add(id);
        }
    }

    /** Очищает список вместе с перечнем показанных записей. */
    private void wipe() {
        adapter.clear();
        shown.clear();
    }

    private FeedRanker.Seen seenPosts() {
        if (seen == null) seen = createSeen();
        return seen;
    }

    /** Записи, которые уже показывались этой учётной записи. */
    protected FeedRanker.Seen createSeen() {
        return new FeedSeen(requireContext().getApplicationContext(),
                String.valueOf(Session.snapshot(requireContext()).userId));
    }

    /** Возвращает ленту к первому экрану: популярный блок и далее по порядку. */
    private void resetToTop() {
        nextFrom = "";
        blockShown = false;
        plainFeed = false;
        emptyTailPages = 0;
        tailEnded = false;
    }

    /** Короткий блок или короткая страница не вызывают прокрутки, поэтому конец ленты проверяем сами. */
    protected void fillIfShort() {
        list.post(() -> {
            if (!isAdded() || getView() == null || loading || showingCache || tailEnded) return;
            LinearLayoutManager lm = (LinearLayoutManager) list.getLayoutManager();
            if (lm != null && (adapter.getItemCount() == 0
                    || lm.findLastVisibleItemPosition() >= adapter.getItemCount() - 5)) {
                loading = true;
                load();
            }
        });
    }

    private boolean currentFeedRequest(int request, long generation) {
        if (!isAdded() || getView() == null || request != feedRequestGeneration) return false;
        if (generation != Session.generation()) {
            refreshSessionIfChanged();
            return false;
        }
        return true;
    }

    protected FeedDiskCache createFeedCache(Context context) { return new FeedDiskCache(context); }

    private void saveCache(JSONObject response, Session.Snapshot session, long epoch, long feedList, boolean recent) {
        if (tagQuery != null) return;
        Context app = requireContext().getApplicationContext();
        FeedDiskCache cache = createFeedCache(app);
        FeedDiskCache.IO.execute(() -> cache.write(session.userId, session.generation,
                epoch, feedList, recent, response, System.currentTimeMillis()));
    }

    private void loadCache(Session.Snapshot session, long epoch, int request, long feedList, boolean recent,
                           FeedRequestState state) {
        if (tagQuery != null) return;
        Context app = requireContext().getApplicationContext();
        android.os.Handler main = new android.os.Handler(android.os.Looper.getMainLooper());
        FeedDiskCache cache = createFeedCache(app);
        FeedDiskCache.IO.execute(() -> {
            JSONObject response = cache.read(session.userId, session.generation,
                    epoch, feedList, recent, System.currentTimeMillis());
            if (response == null) return;
            main.post(() -> {
                try {
                    synchronized (Session.class) {
                        com.vktea.pin.PinGuard.commitIfAllowed(app, epoch, () -> {
                            if (!currentFeedRequest(request, session.generation) || state.appliedLive || adapter.getItemCount() != 0
                                    || listId != feedList || sortRecent != recent) return;
                            JSONObject data = response.getJSONObject("response");
                            Map<Long, Source> sources = parseSources(data);
                            List<Post> posts = new ArrayList<>();
                            JSONArray items = data.getJSONArray("items");
                            long latest = 0;
                            for (int i = 0; i < items.length(); i++) {
                                Post post = parsePost(items.getJSONObject(i), sources);
                                if (post != null) {
                                    posts.add(post);
                                    latest = Math.max(latest, post.date);
                                }
                            }
                            if (recent) java.util.Collections.sort(posts, (a, b) -> Long.compare(b.date, a.date));
                            if (data.has(WINDOW_MARKER)) {
                                // Копия популярного блока хранится уже в порядке показа.
                                windowStart = data.getLong(WINDOW_MARKER);
                                blockShown = true;
                                emptyTailPages = 0;
                                tailEnded = false;
                            }
                            newestDate = latest;
                            nextFrom = "";
                            wipe();
                            adapter.addAll(posts);
                            remember(posts);
                            showingCache = true;
                            cacheStatus.setText(state.failed ? R.string.feed_saved_copy : R.string.feed_saved_updating);
                            cacheStatus.setVisibility(View.VISIBLE);
                        });
                    }
                } catch (Exception ignored) { /* Corrupt or unavailable snapshots never replace live content. */ }
            });
        });
    }

    private static Map<Long, Source> parseSources(JSONObject data) throws Exception {
        Map<Long, Source> sources = new HashMap<>();
        JSONArray profiles = data.optJSONArray("profiles");
        if (profiles != null) {
            for (int i = 0; i < profiles.length(); i++) {
                JSONObject p = profiles.getJSONObject(i);
                sources.put(p.getLong("id"), new Source(
                        p.optString("first_name", "") + " " + p.optString("last_name", ""),
                        p.optString("photo_100", null)));
            }
        }
        JSONArray groups = data.optJSONArray("groups");
        if (groups != null) {
            for (int i = 0; i < groups.length(); i++) {
                JSONObject g = groups.getJSONObject(i);
                sources.put(-g.getLong("id"), new Source(
                        g.optString("name", ""),
                        g.optString("photo_100", null)));
            }
        }
        return sources;
    }

    private Post parsePost(JSONObject item, Map<Long, Source> sources) throws Exception {
        long sourceId = item.optLong("source_id", 0);
        Source source = sources.get(sourceId);
        if (source == null) {
            return null;
        }
        List<String> photoUrls = new ArrayList<>();
        List<ViewerPhoto> photoDetails = new ArrayList<>();
        JSONObject countsHolder = item;
        int likeType = Post.TYPE_POST;
        long likeOwnerId = sourceId;
        long likeItemId = item.optLong("post_id", item.optLong("id", 0));

        String type = item.optString("type", "post");
        String videoPreview = null;
        long videoOwner = 0;
        long videoId = 0;
        List<Post.Card> cards = new ArrayList<>();
        if ("photo".equals(type)) {
            JSONObject photosWrap = item.optJSONObject("photos");
            JSONArray photoItems = photosWrap != null ? photosWrap.optJSONArray("items") : null;
            if (photoItems != null && photoItems.length() > 0) {
                JSONObject first = photoItems.getJSONObject(0);
                countsHolder = first;
                likeType = Post.TYPE_PHOTO;
                likeOwnerId = first.optLong("owner_id", sourceId);
                likeItemId = first.optLong("id", 0);
                for (int i = 0; i < photoItems.length() && photoUrls.size() < 10; i++) {
                    ViewerPhoto photo = ViewerPhoto.parse(photoItems.getJSONObject(i));
                    String u = photo.url.isEmpty() ? null : photo.url;
                    if (u != null) {
                        photoUrls.add(u);
                        photoDetails.add(photo);
                    }
                }
            }
        } else {
            JSONArray attachments = item.optJSONArray("attachments");
            if (attachments != null) {
                for (int i = 0; i < attachments.length(); i++) {
                    JSONObject att = attachments.getJSONObject(i);
                    String attType = att.optString("type");
                    if ("photo".equals(attType)) {
                        ViewerPhoto photo = ViewerPhoto.parse(att.getJSONObject("photo"));
                        String u = photo.url.isEmpty() ? null : photo.url;
                        if (u != null && photoUrls.size() < 10) {
                            photoUrls.add(u);
                            photoDetails.add(photo);
                        }
                    } else if ("video".equals(attType) && videoPreview == null) {
                        JSONObject video = att.getJSONObject("video");
                        String[] vc = {"photo_800", "photo_640", "photo_320", "first_frame_800", "first_frame_320"};
                        for (String key : vc) {
                            String u = video.optString(key, null);
                            if (u != null && !u.isEmpty()) {
                                videoPreview = u;
                                break;
                            }
                        }
                        videoOwner = video.optLong("owner_id", 0);
                        videoId = video.optLong("id", 0);
                    } else {
                        Post.Card card = parseCard(attType, att.optJSONObject(attType));
                        if (card != null) {
                            cards.add(card);
                        }
                    }
                }
            }
        }

        JSONObject likes = countsHolder.optJSONObject("likes");
        JSONObject comments = countsHolder.optJSONObject("comments");
        JSONObject reposts = countsHolder.optJSONObject("reposts");
        JSONObject views = countsHolder.optJSONObject("views");
        Post post = new Post(
                sourceId,
                source.name,
                source.photo,
                item.optString("text", ""),
                item.optLong("date", 0),
                photoUrls,
                likes != null ? likes.optInt("count", 0) : 0,
                comments != null ? comments.optInt("count", 0) : 0,
                reposts != null ? reposts.optInt("count", 0) : 0,
                views != null ? views.optInt("count", 0) : 0,
                likes != null && likes.optInt("user_likes", 0) == 1,
                likeType,
                likeOwnerId,
                likeItemId);

        post.readShareMetadata(countsHolder);

        post.photoDetails.addAll(photoDetails);
        post.videoPreview = videoPreview;
        post.videoOwner = videoOwner;
        post.videoId = videoId;
        post.cards.addAll(cards);

        JSONArray copyHistory = item.optJSONArray("copy_history");
        if (copyHistory != null && copyHistory.length() > 0) {
            JSONObject orig = copyHistory.getJSONObject(0);
            long fromId = orig.optLong("from_id", orig.optLong("owner_id", 0));
            Source origSource = sources.get(fromId);
            if (origSource != null) {
                post.repostAuthorName = origSource.name;
                post.repostAuthorPhoto = origSource.photo;
            }
            post.repostDate = orig.optLong("date", 0);
            post.repostText = orig.optString("text", "");
            post.repostOwnerId = orig.optLong("owner_id", fromId);
            post.repostPostId = orig.optLong("id", 0);
            JSONArray origAtt = orig.optJSONArray("attachments");
            if (origAtt != null) {
                for (int i = 0; i < origAtt.length() && post.repostPhotos.size() < 10; i++) {
                    JSONObject att = origAtt.getJSONObject(i);
                    if ("photo".equals(att.optString("type"))) {
                        ViewerPhoto photo = ViewerPhoto.parse(att.getJSONObject("photo"));
                        String u = photo.url.isEmpty() ? null : photo.url;
                        if (u != null) {
                            post.repostPhotos.add(u);
                            post.repostPhotoDetails.add(photo);
                        }
                    }
                }
            }
        }
        return post;
    }

    private Post.Card parseCard(String type, JSONObject o) {
        if (o == null) {
            return null;
        }
        Post.Card card = new Post.Card();
        card.type = type;
        try {
            switch (type) {
                case "poll": {
                    card.title = o.optString("question", "");
                    card.pollId = o.optLong("id", 0);
                    card.pollOwnerId = o.optLong("owner_id", 0);
                    card.pollAnonymous = o.optInt("anonymous", 0) == 1;
                    card.pollMultiple = o.optInt("multiple", 0) == 1;
                    long myAnswer = -1;
                    JSONObject answerJson = o.optJSONObject("answer");
                    if (answerJson != null && answerJson.optInt("id", -1) > 0) {
                        myAnswer = answerJson.getLong("id");
                        card.pollVoted = true;
                    }
                    card.pollAnswerId = myAnswer;
                    JSONArray answers = o.optJSONArray("answers");
                    int votedTotal = 0;
                    if (answers != null) {
                        for (int i = 0; i < answers.length(); i++) {
                            JSONObject a = answers.getJSONObject(i);
                            Post.PollOption option = new Post.PollOption(
                                    a.getLong("id"), a.optString("text", ""),
                                    a.optDouble("rate", 0), a.optInt("votes", 0));
                            votedTotal += option.votes;
                            card.options.add(option);
                        }
                    }
                    card.pollTotal = votedTotal;
                    return card;
                }
                case "audio":
                case "audio_message": {
                    if ("audio".equals(type)) {
                        card.title = o.optString("title", "");
                        card.subtitle = o.optString("artist", "");
                        card.audioUrl = o.optString("url", "");
                        card.duration = o.optInt("duration", 0);
                    } else {
                        card.title = "Голосовое сообщение";
                        card.subtitle = "";
                        card.audioUrl = o.optString("link_mp3", "");
                        card.duration = o.optInt("duration", 0);
                    }
                    return card;
                }
                case "link": {
                    card.title = o.optString("title", "");
                    card.subtitle = o.optString("caption", o.optString("description", ""));
                    card.linkUrl = o.optString("url", "");
                    JSONObject photo = o.optJSONObject("photo");
                    if (photo != null) {
                        card.imagePhoto = ViewerPhoto.parse(photo);
                        card.imageUrl = card.imagePhoto.url;
                    } else if (o.has("photo_130")) {
                        card.imageUrl = o.optString("photo_130");
                    }
                    return card;
                }
                case "article": {
                    card.title = o.optString("title", "");
                    int articleViews = o.optInt("views", 0);
                    card.subtitle = articleViews > 0
                            ? FeedAdapter.formatCount(articleViews) + " просмотров" : "";
                    card.linkUrl = o.optString("url", "");
                    JSONObject photo = o.optJSONObject("photo");
                    if (photo == null) {
                        photo = o.optJSONObject("cover_photo");
                    }
                    if (photo != null) {
                        card.imagePhoto = ViewerPhoto.parse(photo);
                        card.imageUrl = card.imagePhoto.url;
                    }
                    return card;
                }
                case "doc": {
                    card.title = o.optString("title", "");
                    card.subtitle = o.optInt("size", 0) / 1024 + " КБ";
                    card.linkUrl = o.optString("url", "");
                    return card;
                }
                case "geo": {
                    JSONObject place = o.optJSONObject("place");
                    card.title = place != null ? place.optString("title", "") : "";
                    return card;
                }
                case "sticker": {
                    card.imageUrl = o.optString("photo_256", o.optString("photo_128", ""));
                    return card;
                }
                case "album": {
                    card.title = o.optString("title", "");
                    card.linkUrl = "https://m.vk.com/album" + o.optLong("owner_id") + "_" + o.optLong("id");
                    JSONArray thumbs = o.optJSONArray("thumbs");
                    if (thumbs != null) {
                        for (int i = 0; i < thumbs.length() && i < 3; i++) {
                            JSONObject t = thumbs.getJSONObject(i);
                            ViewerPhoto photo = ViewerPhoto.parse(t);
                            if (!photo.url.isEmpty()) {
                                card.photos.add(photo.url);
                                card.photoDetails.add(photo);
                            }
                        }
                    }
                    return card;
                }
                case "note": {
                    card.title = o.optString("title", "");
                    card.linkUrl = "https://m.vk.com/note" + o.optLong("owner_id") + "_" + o.optLong("id");
                    return card;
                }
                case "market": {
                    card.title = o.optString("title", "");
                    card.subtitle = o.optString("price", "");
                    JSONObject photo = o.optJSONObject("photo");
                    if (photo != null) {
                        card.imagePhoto = ViewerPhoto.parse(photo);
                        card.imageUrl = card.imagePhoto.url;
                    }
                    card.linkUrl = "https://m.vk.com/market";
                    return card;
                }
                case "gift":
                case "graffiti": {
                    card.imageUrl = o.optString("photo_256", o.optString("url", ""));
                    return card;
                }
                default:
                    return null;
            }
        } catch (Exception e) {
            return null;
        }
    }

    private String pickPhotoUrl(JSONObject photo) {
        String url = PostPhoto.bestUrl(photo);
        return url.isEmpty() ? null : url;
    }

    private static class Source {
        final String name;
        final String photo;

        Source(String name, String photo) {
            this.name = name;
            this.photo = photo;
        }
    }
}
