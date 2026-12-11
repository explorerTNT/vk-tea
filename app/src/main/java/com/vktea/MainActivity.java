package com.vktea;

import android.content.Intent;
import android.os.Bundle;
import android.view.View;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.PopupMenu;
import android.widget.TextView;
import android.widget.Toast;

import androidx.appcompat.app.ActionBarDrawerToggle;
import androidx.appcompat.app.AppCompatActivity;
import androidx.core.content.ContextCompat;
import androidx.core.graphics.Insets;
import androidx.core.view.ViewCompat;
import androidx.core.view.WindowInsetsCompat;
import androidx.drawerlayout.widget.DrawerLayout;
import androidx.recyclerview.widget.LinearLayoutManager;
import androidx.recyclerview.widget.RecyclerView;

import com.google.android.material.appbar.MaterialToolbar;
import com.vktea.auth.AuthActivity;
import com.vktea.auth.Session;
import com.vktea.menu.LeftMenuAdapter;
import com.vktea.menu.MenuEntry;
import com.vktea.ui.PlaceholderFragment;

import java.util.ArrayList;
import java.util.List;

public class MainActivity extends com.vktea.ui.TeaActivity implements MenuEntry.Callback {

    private static final String STATE_SECTION = "current_section";
    private static final String STATE_B_DESTINATION = "style_b_destination";
    private static final String STATE_B_FORCE = "style_b_force";
    private static final String STATE_B_SESSION = "style_b_session";
    private static final String ACTION_OPEN_AUDIO = "com.vktea.action.OPEN_AUDIO";
    public static final String ACTION_OPEN_MESSAGES = "com.vktea.action.OPEN_MESSAGES";
    /** Открывает профиль пользователя при запуске (клик по авторе пересланного сообщения). */
    public static final String EXTRA_OPEN_PROFILE = "open_profile_id";

    private DrawerLayout drawer;
    private RecyclerView menuView;
    private LeftMenuAdapter menuAdapter;
    private List<MenuEntry> menu;
    private int currentId;
    private long feedListId;
    private boolean feedSortRecent = false;
    private TextView toolbarTitle;
    private TextView toolbarBadge;
    private com.vktea.ui.AudioMiniPlayerView miniPlayer;
    private com.vktea.ui.StyleBBottomBar styleBBottomBar;
    private final android.os.Handler styleBNavigationHandler = new android.os.Handler(android.os.Looper.getMainLooper());
    private int styleBPendingDestination;
    private boolean styleBPendingForce, styleBPendingHandoff;
    private final Runnable styleBNavigation = this::runStyleBNavigation;
    private boolean countersStarted, countersLoading, countersPending;
    private long countersSessionGeneration = -1;
    private long countersLifecycleGeneration;
    private long countersRequestGeneration;
    private long headerSessionGeneration = -1;
    private String headerAccountId, counterAccountId;
    private boolean authoritativeCountersLoaded;
    private ArtistSearchNavigationState artistSearchNavigation;

    /** Pending handoffs survive rotation in memory but are never written to saved state. */
    public static final class ArtistSearchNavigationState extends androidx.lifecycle.ViewModel {
        private com.vktea.audio.ArtistSearchRequest.Claim pending;
        private com.vktea.audio.SimilarTracksRequest.Claim pendingSimilar;
    }
    private com.vktea.menu.BirthdayController birthdays;
    private com.vktea.menu.MenuGroupsController menuGroups;
    private boolean menuFriendsExpanded, menuFriendsLoading, menuFriendsFailed;
    private List<com.vktea.friends.Friend> menuFriends = java.util.Collections.emptyList();
    private boolean dateReceiverRegistered;
    private final android.content.BroadcastReceiver dateUpdates = new android.content.BroadcastReceiver() {
        @Override public void onReceive(android.content.Context context, Intent intent) {
            if (birthdays != null && drawer != null && drawer.isDrawerOpen(findViewById(R.id.left_menu_drawer))) {
                birthdays.opened();
            }
        }
    };
    private final com.vktea.msg.MessageLongPoll.Listener messageUpdates = this::refreshCounters;
    private final Runnable sessionUpdates = this::onSessionChanged;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        if (com.vktea.pin.PinGuard.interceptExternal(this, getIntent())) return;
        if (!Session.isAuthorized(this)) {
            startActivity(new Intent(this, AuthActivity.class));
            finish();
            return;
        }
        artistSearchNavigation = new androidx.lifecycle.ViewModelProvider(this).get(ArtistSearchNavigationState.class);
        setContentView(R.layout.activity_main);
        androidx.core.view.WindowCompat.getInsetsController(getWindow(), getWindow().getDecorView())
                .setAppearanceLightNavigationBars(false);

        menu = com.vktea.menu.MenuOrderPreferences.load(this, buildMenu());

        drawer = findViewById(R.id.drawer);
        View burger = findViewById(R.id.toolbar_burger);
        toolbarTitle = findViewById(R.id.toolbar_title);
        toolbarBadge = findViewById(R.id.toolbar_badge);
        miniPlayer = findViewById(R.id.audio_mini_player);
        if (com.vktea.ui.AppearanceSettings.isStyleB(this)) {
            // In B the compact player belongs under the current section, while
            // the classic layout keeps it inside the drawer as before.
            LinearLayout menuDrawer = findViewById(R.id.left_menu_drawer);
            LinearLayout mainContent = (LinearLayout) findViewById(R.id.content).getParent();
            menuDrawer.removeView(miniPlayer);
            mainContent.addView(miniPlayer, new LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT));
            styleBBottomBar = new com.vktea.ui.StyleBBottomBar(this, this::navigateStyleB);
            mainContent.addView(styleBBottomBar, new LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT));
        }

        burger.setOnClickListener(v -> drawer.openDrawer(findViewById(R.id.left_menu_drawer)));

        View titleBtn = findViewById(R.id.toolbar_title_btn);
        titleBtn.setOnClickListener(this::showSectionDropdown);

        findViewById(R.id.toolbar_search).setOnClickListener(v -> {
            androidx.fragment.app.Fragment current = getSupportFragmentManager().findFragmentById(R.id.content);
            if (currentId == R.id.menu_audios && current instanceof com.vktea.ui.AudioFragment) {
                ((com.vktea.ui.AudioFragment) current).showAudioSearch();
            } else if (current instanceof com.vktea.friends.FriendsFragment) {
                ((com.vktea.friends.FriendsFragment) current).showFriendsSearch();
            } else if (current instanceof com.vktea.groups.GroupsFragment) {
                ((com.vktea.groups.GroupsFragment) current).showGroupsSearch();
            } else if (current instanceof com.vktea.documents.DocumentsFragment) {
                ((com.vktea.documents.DocumentsFragment) current).showDocumentsSearch();
            } else {
                startActivity(new Intent(this, com.vktea.search.SearchActivity.class));
            }
        });
        getSupportFragmentManager().addOnBackStackChangedListener(this::updateContentTitle);

        ActionBarDrawerToggle toggle = new ActionBarDrawerToggle(this, drawer, null, 0, 0) {
            @Override
            public void onDrawerSlide(View drawerView, float slideOffset) {
                super.onDrawerSlide(drawerView, Math.min(slideOffset, 0.02f));
            }

            @Override public void onDrawerOpened(View drawerView) {
                super.onDrawerOpened(drawerView);
                openBirthdayMenu();
            }
        };
        drawer.addDrawerListener(toggle);
        toggle.syncState();

        menuView = findViewById(R.id.left_menu);
        menuView.setLayoutManager(new LinearLayoutManager(this));

        currentId = savedInstanceState != null
                ? savedInstanceState.getInt(STATE_SECTION, R.id.menu_news) : R.id.menu_news;
        menuAdapter = new LeftMenuAdapter(menu, this, currentId);
        menuAdapter.setBirthdayActions(this::openBirthdayProfile, () -> {
            if (birthdays != null) birthdays.retry();
        });
        menuAdapter.setExpandableActions(this::toggleMenuFriends, this::toggleMenuGroups,
                this::refreshMenuFriends, this::refreshMenuGroups,
                this::openBirthdayProfile, this::openMenuGroup);
        menuView.setAdapter(menuAdapter);
        com.vktea.util.RecyclerSteady.steady(menuView);
        ViewCompat.setOnApplyWindowInsetsListener(menuView, (v, insets) -> {
            Insets bars = insets.getInsets(WindowInsetsCompat.Type.systemBars());
            menuAdapter.setSystemInsets(bars.top, bars.bottom);
            return insets;
        });

        toolbarTitle.setText(getString(R.string.section_news));

        loadUserFeedLists();

        if (savedInstanceState == null) {
            announceUpdateIfInstalled();
            checkForUpdates(false);
        }

        Session.Snapshot initialSession = Session.snapshot(this);
        headerSessionGeneration = initialSession.generation;
        headerAccountId = initialSession.userId;
        loadHeaderUser();

        com.vktea.audio.ArtistSearchRequest.Claim searchClaim =
                com.vktea.audio.ArtistSearchRequest.consume(this, getIntent());
        com.vktea.audio.SimilarTracksRequest.Claim similarClaim =
                com.vktea.audio.SimilarTracksRequest.consume(this, getIntent());
        if (searchClaim != null) {
            artistSearchNavigation.pendingSimilar = null;
            artistSearchNavigation.pending = searchClaim;
        } else if (similarClaim != null) {
            artistSearchNavigation.pending = null;
            artistSearchNavigation.pendingSimilar = similarClaim;
        }
        if (deliverArtistSearch()) {
            // The selected audio section is opened by the handoff.
        } else if (ACTION_OPEN_AUDIO.equals(getIntent().getAction())) {
            getIntent().setAction(null);
            showSection(R.id.menu_audios);
        } else if (ACTION_OPEN_MESSAGES.equals(getIntent().getAction())) {
            getIntent().setAction(null);
            showSection(R.id.menu_messages);
        } else if (getIntent().hasExtra(EXTRA_OPEN_PROFILE)) {
            long profileId = getIntent().getLongExtra(EXTRA_OPEN_PROFILE, 0);
            getIntent().removeExtra(EXTRA_OPEN_PROFILE);
            currentId = R.id.menu_news;
            showSection(currentId);
            if (profileId != 0) openFragment(com.vktea.feed.ProfileFragment.newInstance(profileId),
                    R.string.section_news);
        } else if (savedInstanceState == null) {
            showSection(currentId);
        } else {
            for (MenuEntry entry : menu) {
                if (entry.id == currentId) {
                    toolbarTitle.setText(currentId == R.id.menu_audios ? R.string.audio_my_music : entry.titleRes);
                    break;
                }
            }
        }
        updateContentTitle();
        if (styleBBottomBar != null && savedInstanceState != null && styleBPendingDestination == 0
                && savedInstanceState.getLong(STATE_B_SESSION, -1) == Session.generation()) {
            int pending = savedInstanceState.getInt(STATE_B_DESTINATION, 0);
            if (pending != 0) requestStyleBNavigation(pending, savedInstanceState.getBoolean(STATE_B_FORCE), false);
        }
    }

    private void loadHeaderUser() {
        final long profileSessionGeneration = Session.generation();
        com.vktea.api.VKApi.get(this, "users.get", "fields=photo_200,status,counters,cover", new com.vktea.api.VKApi.Callback() {
            @Override
            public void success(org.json.JSONObject response) {
                try {
                    org.json.JSONObject u = response.getJSONArray("response").getJSONObject(0);
                    com.vktea.api.User.Counters counters = null;
                    if (u.has("counters")) {
                        org.json.JSONObject c = u.getJSONObject("counters");
                        counters = new com.vktea.api.User.Counters(
                                c.optInt("friends", 0),
                                c.optInt("messages", 0),
                                c.optInt("notifications", 0),
                                c.optInt("groups", 0));
                    }
                    String coverUrl = null;
                    org.json.JSONObject cover = u.optJSONObject("cover");
                    if (cover != null && cover.optInt("enabled", 0) == 1) {
                        org.json.JSONArray images = cover.optJSONArray("images");
                        if (images != null) {
                            for (int i = 0; i < images.length(); i++) {
                                org.json.JSONObject img = images.optJSONObject(i);
                                if (img != null && "o".equals(img.optString("type", ""))) {
                                    coverUrl = img.optString("url", null);
                                }
                            }
                            if (coverUrl == null && images.length() > 0) {
                                coverUrl = images.optJSONObject(images.length() - 1).optString("url", null);
                            }
                        }
                    }
                    final com.vktea.api.User user = new com.vktea.api.User(
                            u.getLong("id"),
                            u.optString("first_name", ""),
                            u.optString("last_name", ""),
                            u.optString("photo_200", null),
                            u.optString("status", ""),
                            counters,
                            coverUrl);
                    runOnUiThread(() -> {
                        if (isFinishing() || isDestroyed() || profileSessionGeneration != Session.generation()) return;
                        synchronizeCounterSession();
                        menuAdapter.setHeaderUser(user, !authoritativeCountersLoaded);
                        // Preserve the original badge if the dedicated counter request fails,
                        // without letting an older profile response replace fresher counters.
                        if (!authoritativeCountersLoaded && user.counters != null) {
                            updateCounterBadge(user.counters.messages, user.counters.notifications);
                        }
                    });
                } catch (Exception ignored) {
                }
            }

            @Override
            public void error(Exception e) {
            }
        });

    }

    private void updateContentTitle() {
        androidx.fragment.app.Fragment current = getSupportFragmentManager().findFragmentById(R.id.content);
        int title, section = 0;
        if (current instanceof com.vktea.feed.ProfileFragment) title = ((com.vktea.feed.ProfileFragment) current).navigationTitleRes();
        else if (current instanceof com.vktea.feed.NewsFeedFragment) { title = R.string.section_news; section = R.id.menu_news; }
        else if (current instanceof com.vktea.friends.FriendsFragment) { title = R.string.section_friends; section = R.id.menu_friends; }
        else if (current instanceof com.vktea.groups.GroupsFragment) { title = R.string.section_groups; section = R.id.menu_groups; }
        else if (current instanceof com.vktea.notifications.NotificationsFragment) { title = R.string.section_feedback; section = R.id.menu_feedback; }
        else if (current instanceof com.vktea.documents.DocumentsFragment) { title = R.string.section_docs; section = R.id.menu_docs; }
        else if (current instanceof com.vktea.photos.PhotosFragment) { title = R.string.section_photos; section = R.id.menu_photos; }
        else if (current instanceof com.vktea.videos.VideosFragment) { title = R.string.section_videos; section = R.id.menu_videos; }
        else if (current instanceof com.vktea.fave.FaveFragment) { title = R.string.section_fave; section = R.id.menu_fave; }
        else if (current instanceof com.vktea.msg.DialogsFragment) { title = R.string.section_messages; section = R.id.menu_messages; }
        else if (current instanceof com.vktea.ui.AudioFragment) { title = R.string.audio_my_music; section = R.id.menu_audios; }
        else if (current instanceof com.vktea.ui.SettingsFragment) { title = R.string.section_settings; section = R.id.menu_settings; }
        else return;
        if (section != 0) {
            currentId = section;
            if (menuAdapter != null) menuAdapter.setSelectedId(section);
        }
        if (styleBBottomBar != null) {
            int selected = section;
            if (current instanceof com.vktea.feed.ProfileFragment && current.getArguments() != null) {
                long profileId = current.getArguments().getLong("user_id");
                if (profileId < 0) selected = R.id.menu_groups;
                else if (String.valueOf(profileId).equals(Session.getUserId(this))) selected = R.id.style_b_nav_profile;
            }
            styleBBottomBar.setSelectedSection(selected);
        }
        toolbarTitle.setText(title);
    }

    @Override protected void onStart() {
        super.onStart();
        if (menuAdapter != null) {
            Session.addChangeListener(sessionUpdates);
            onSessionChanged();
            android.content.IntentFilter dateFilter = new android.content.IntentFilter(Intent.ACTION_DATE_CHANGED);
            dateFilter.addAction(Intent.ACTION_TIME_CHANGED);
            dateFilter.addAction(Intent.ACTION_TIMEZONE_CHANGED);
            if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.TIRAMISU) {
                registerReceiver(dateUpdates, dateFilter, android.content.Context.RECEIVER_NOT_EXPORTED);
            } else {
                // The filter contains only protected system date/time broadcasts.
                registerReceiver(dateUpdates, dateFilter);
            }
            dateReceiverRegistered = true;
            if (drawer.isDrawerOpen(findViewById(R.id.left_menu_drawer))) openBirthdayMenu();
        }
        if (miniPlayer != null) miniPlayer.start();
        if (!countersStarted && Session.isAuthorized(this) && toolbarBadge != null) {
            countersLifecycleGeneration++;
            countersStarted = true;
            subscribeCounterUpdates();
            refreshCounters();
        }
    }

    @Override protected void onStop() {
        Session.removeChangeListener(sessionUpdates);
        if (dateReceiverRegistered) { unregisterReceiver(dateUpdates); dateReceiverRegistered = false; }
        if (miniPlayer != null) miniPlayer.stop();
        countersStarted = false;
        countersLifecycleGeneration++;
        countersRequestGeneration++;
        countersLoading = false;
        countersPending = false;
        unsubscribeCounterUpdates();
        super.onStop();
    }

    @Override protected void onDestroy() {
        styleBNavigationHandler.removeCallbacks(styleBNavigation);
        if (birthdays != null) { birthdays.close(); birthdays = null; }
        if (menuGroups != null) { menuGroups.close(); menuGroups = null; }
        super.onDestroy();
    }

    protected com.vktea.friends.FriendsRepository createBirthdayRepository() {
        return com.vktea.friends.FriendsRepository.create(this);
    }

    protected com.vktea.groups.GroupsRepository createMenuGroupsRepository() {
        return com.vktea.groups.GroupsRepository.create(this);
    }

    private void toggleMenuFriends() {
        if (headerSessionGeneration != Session.generation()) { onSessionChanged(); return; }
        menuFriendsExpanded = !menuFriendsExpanded;
        renderMenuFriends();
        if (menuFriendsExpanded && birthdays == null) openBirthdayMenu();
    }

    private void refreshMenuFriends() {
        if (headerSessionGeneration != Session.generation()) { onSessionChanged(); return; }
        if (birthdays == null) openBirthdayMenu(); else birthdays.retry();
    }

    private void renderMenuFriends() {
        if (menuAdapter != null) menuAdapter.setFriendsSection(menuFriendsExpanded,
                menuFriendsLoading, menuFriendsFailed, menuFriends, headerSessionGeneration);
    }

    private void toggleMenuGroups() {
        if (headerSessionGeneration != Session.generation()) { onSessionChanged(); return; }
        if (menuGroups == null) {
            menuGroups = new com.vktea.menu.MenuGroupsController(this, createMenuGroupsRepository(),
                    (expanded, loading, failed, groups) -> {
                        if (!isFinishing() && !isDestroyed()) menuAdapter.setGroupsSection(expanded, loading, failed, groups, headerSessionGeneration);
                    });
        }
        menuGroups.toggle();
    }

    private void refreshMenuGroups() { if (menuGroups != null) menuGroups.refresh(); }

    private void openMenuGroup(long id) {
        if (id <= 0 || headerSessionGeneration != Session.generation() || !Session.isAuthorized(this)) return;
        openFragment(com.vktea.feed.ProfileFragment.newInstance(-id), R.string.groups_profile_title);
    }

    private void openBirthdayMenu() {
        if (isFinishing() || isDestroyed() || menuAdapter == null) return;
        if (birthdays == null) {
            birthdays = new com.vktea.menu.BirthdayController(this, createBirthdayRepository(),
                    java.util.Calendar::getInstance, new com.vktea.menu.BirthdayController.View() {
                        @Override public void render(com.vktea.menu.BirthdayDates.Result result, boolean failed) {
                            if (!isFinishing() && !isDestroyed()) menuAdapter.setBirthdays(result, failed, headerSessionGeneration);
                        }
                        @Override public void renderFriends(List<com.vktea.friends.Friend> friends, boolean loading, boolean failed) {
                            if (isFinishing() || isDestroyed()) return;
                            menuFriends = new ArrayList<>(friends);
                            menuFriendsLoading = loading;
                            menuFriendsFailed = failed;
                            renderMenuFriends();
                        }
                    });
        }
        birthdays.opened();
    }

    private void openBirthdayProfile(long id) {
        if (id <= 0 || headerSessionGeneration != Session.generation() || !Session.isAuthorized(this)) return;
        openFragment(com.vktea.feed.ProfileFragment.newInstance(id), R.string.profile_title);
    }

    protected void subscribeCounterUpdates() { com.vktea.msg.MessageLongPoll.get(this).addListener(messageUpdates); }
    protected void unsubscribeCounterUpdates() { com.vktea.msg.MessageLongPoll.get(this).removeListener(messageUpdates); }
    protected void onCounterEvent() { refreshCounters(); }
    protected void requestCounters(com.vktea.api.VKApi.Callback callback) {
        com.vktea.api.VKApi.get(this, "account.getCounters", "filter=messages,notifications", callback);
    }

    /** Refresh both badges from VK after confirmed mark-as-viewed; never guess a local zero. */
    public void refreshNotificationCounters(long expectedSession) {
        synchronized (Session.class) {
            if (expectedSession != Session.generation() || !countersStarted || !Session.isAuthorized(this)) return;
            final long requestGeneration = ++countersRequestGeneration;
            final long requestLifecycle = countersLifecycleGeneration;
            authoritativeCountersLoaded = true; // Do not let an older profile response restore stale badge counts.
            countersLoading = true; countersPending = false;
            requestCounters(new com.vktea.api.VKApi.Callback() {
                @Override public void success(org.json.JSONObject response) {
                    org.json.JSONObject data = response == null ? null : response.optJSONObject("response");
                    boolean valid = validCounters(data);
                    if (current()) {
                        if (valid) {
                            synchronizeCounterSession();
                            authoritativeCountersLoaded = true;
                            updateCounterBadge(data.optInt("messages"), data.optInt("notifications"));
                        }
                        Toast.makeText(MainActivity.this, valid ? R.string.notifications_mark_success
                                : R.string.notifications_counter_unconfirmed, Toast.LENGTH_LONG).show();
                    }
                    finishCounters(requestGeneration);
                }
                @Override public void error(Exception ignored) {
                    if (current()) Toast.makeText(MainActivity.this, R.string.notifications_counter_unconfirmed, Toast.LENGTH_LONG).show();
                    finishCounters(requestGeneration);
                }
                private boolean current() {
                    return countersStarted && !isFinishing() && !isDestroyed()
                            && requestGeneration == countersRequestGeneration
                            && requestLifecycle == countersLifecycleGeneration && expectedSession == Session.generation();
                }
            });
        }
    }

    private void onSessionChanged() {
        if (menuAdapter == null || isFinishing() || isDestroyed()) return;
        Session.Snapshot session = Session.snapshot(this);
        if (headerSessionGeneration == session.generation) return;
        boolean sameAccount = headerAccountId != null && !headerAccountId.isEmpty()
                && headerAccountId.equals(session.userId) && session.token != null && !session.token.isEmpty();
        headerSessionGeneration = session.generation;
        headerAccountId = session.userId;
        menuFriendsExpanded = menuFriendsLoading = menuFriendsFailed = false;
        menuFriends = java.util.Collections.emptyList();
        renderMenuFriends();
        if (menuGroups != null) menuGroups.sessionChanged();
        else menuAdapter.setGroupsSection(false, false, false, java.util.Collections.emptyList(), session.generation);
        if (birthdays != null) {
            birthdays.sessionChanged();
            if (drawer.isDrawerOpen(findViewById(R.id.left_menu_drawer))) birthdays.opened();
        }
        if (!sameAccount) {
            menuAdapter.setHeaderUser(null);
            userFeedLists.clear();
            feedListId = 0;
            if (styleBBottomBar != null) {
                styleBNavigationHandler.removeCallbacks(styleBNavigation);
                styleBPendingDestination = 0;
                styleBPendingHandoff = false;
                if (artistSearchNavigation != null) {
                    artistSearchNavigation.pending = null;
                    artistSearchNavigation.pendingSimilar = null;
                }
                updateContentTitle();
            }
        }
        countersRequestGeneration++;
        countersLoading = false;
        countersPending = false;
        synchronizeCounterSession();
        if (session.token != null && !session.token.isEmpty()) {
            loadHeaderUser();
            loadUserFeedLists();
            if (countersStarted) refreshCounters();
        }
    }

    private void refreshCounters() {
        String token = Session.getToken(this);
        if (!countersStarted || token == null || token.isEmpty()) return;
        if (headerSessionGeneration != Session.generation()) { onSessionChanged(); return; }
        synchronizeCounterSession();
        if (countersLoading) { countersPending = true; return; }
        countersLoading = true;
        countersPending = false;
        final long requestGeneration = ++countersRequestGeneration;
        final long requestSessionGeneration = countersSessionGeneration;
        final long requestLifecycleGeneration = countersLifecycleGeneration;
        requestCounters(new com.vktea.api.VKApi.Callback() {
            @Override public void success(org.json.JSONObject response) {
                org.json.JSONObject data = response == null ? null : response.optJSONObject("response");
                if (countersStarted && data != null && requestGeneration == countersRequestGeneration
                        && requestSessionGeneration == Session.generation()
                        && requestLifecycleGeneration == countersLifecycleGeneration) {
                    synchronizeCounterSession();
                    authoritativeCountersLoaded = true;
                    updateCounterBadge(data.optInt("messages"), data.optInt("notifications"));
                }
                finishCounters(requestGeneration);
            }
            @Override public void error(Exception ignored) { finishCounters(requestGeneration); }
        });
    }

    private void synchronizeCounterSession() {
        Session.Snapshot session = Session.snapshot(this);
        if (countersSessionGeneration == session.generation) return;
        boolean sameAccount = counterAccountId != null && !counterAccountId.isEmpty()
                && counterAccountId.equals(session.userId) && session.token != null && !session.token.isEmpty();
        countersSessionGeneration = session.generation;
        counterAccountId = session.userId;
        authoritativeCountersLoaded = false;
        if (!sameAccount) {
            toolbarBadge.setVisibility(View.GONE);
            toolbarBadge.setText("");
            if (styleBBottomBar != null) styleBBottomBar.setUnreadCount(0);
        }
    }

    private void updateCounterBadge(int messages, int notifications) {
        long count = (long) Math.max(0, messages) + Math.max(0, notifications);
        toolbarBadge.setVisibility(count > 0 ? View.VISIBLE : View.GONE);
        toolbarBadge.setText(String.valueOf(count));
        if (styleBBottomBar != null) styleBBottomBar.setUnreadCount(messages);
        if (menuAdapter != null) menuAdapter.setNotificationCounters(messages, notifications);
    }

    private static boolean validCounters(org.json.JSONObject data) {
        return data != null && validCounter(data.opt("messages")) && validCounter(data.opt("notifications"));
    }
    private static boolean validCounter(Object value) {
        if (!(value instanceof Number)) return false;
        double number = ((Number) value).doubleValue();
        return Double.isFinite(number) && number >= 0 && number <= Integer.MAX_VALUE && number == Math.rint(number);
    }

    private void finishCounters(long requestGeneration) {
        if (requestGeneration != countersRequestGeneration) return;
        countersLoading = false;
        if (countersPending && countersStarted) { countersPending = false; refreshCounters(); }
    }

    @Override
    protected void onNewIntent(Intent intent) {
        super.onNewIntent(intent);
        if (com.vktea.pin.PinGuard.interceptExternal(this, intent)) return;
        setIntent(intent);
        com.vktea.audio.ArtistSearchRequest.Claim searchClaim =
                com.vktea.audio.ArtistSearchRequest.consume(this, intent);
        com.vktea.audio.SimilarTracksRequest.Claim similarClaim =
                com.vktea.audio.SimilarTracksRequest.consume(this, intent);
        if (searchClaim != null && artistSearchNavigation != null) {
            artistSearchNavigation.pendingSimilar = null;
            artistSearchNavigation.pending = searchClaim;
            deliverArtistSearch();
        } else if (similarClaim != null && artistSearchNavigation != null) {
            artistSearchNavigation.pending = null;
            artistSearchNavigation.pendingSimilar = similarClaim;
            deliverArtistSearch();
        } else if (menu != null && ACTION_OPEN_MESSAGES.equals(intent.getAction())) {
            intent.setAction(null);
            if (styleBBottomBar != null) requestStyleBNavigation(R.id.menu_messages, false, false);
            else showSection(R.id.menu_messages);
        } else if (menu != null && ACTION_OPEN_AUDIO.equals(intent.getAction())) {
            intent.setAction(null);
            if (styleBBottomBar != null) requestStyleBNavigation(R.id.menu_audios, false, false);
            else showSection(R.id.menu_audios);
        }
    }

    @Override protected void onPostResume() {
        super.onPostResume();
        if (styleBBottomBar != null && styleBPendingDestination != 0) {
            styleBNavigationHandler.removeCallbacks(styleBNavigation);
            styleBNavigationHandler.post(styleBNavigation);
        } else deliverArtistSearch();
    }

    private boolean deliverArtistSearch() {
        if (artistSearchNavigation == null || (artistSearchNavigation.pending == null
                && artistSearchNavigation.pendingSimilar == null) || menu == null
                || getSupportFragmentManager().isStateSaved()) return false;
        if (styleBBottomBar != null) {
            requestStyleBNavigation(R.id.menu_audios, true, true);
            return true;
        }
        return deliverArtistSearchNow();
    }

    private boolean deliverArtistSearchNow() {
        if (artistSearchNavigation == null || (artistSearchNavigation.pending == null
                && artistSearchNavigation.pendingSimilar == null) || menu == null
                || getSupportFragmentManager().isStateSaved()) return false;
        com.vktea.audio.SimilarTracksRequest.Claim similar = artistSearchNavigation.pendingSimilar;
        artistSearchNavigation.pendingSimilar = null;
        if (similar != null) {
            synchronized (Session.class) {
                if (Session.generation() != similar.sessionGeneration || !Session.isAuthorized(this)) return false;
                showSection(R.id.menu_audios, com.vktea.ui.AudioFragment.forSimilarTracks(
                        similar.targetAudio, similar.sessionGeneration));
                return true;
            }
        }
        com.vktea.audio.ArtistSearchRequest.Claim claim = artistSearchNavigation.pending;
        artistSearchNavigation.pending = null;
        synchronized (Session.class) {
            if (Session.generation() != claim.sessionGeneration || !Session.isAuthorized(this)) return false;
            com.vktea.ui.AudioFragment fragment = com.vktea.ui.AudioFragment.forArtistSearch(
                    claim.artist, claim.sessionGeneration);
            showSection(R.id.menu_audios, fragment);
            return true;
        }
    }

    @Override
    protected void onSaveInstanceState(Bundle outState) {
        outState.putInt(STATE_SECTION, currentId);
        if (styleBPendingDestination != 0 && !styleBPendingHandoff) {
            outState.putInt(STATE_B_DESTINATION, styleBPendingDestination);
            outState.putBoolean(STATE_B_FORCE, styleBPendingForce);
            outState.putLong(STATE_B_SESSION, Session.generation());
        }
        super.onSaveInstanceState(outState);
    }

    private void showSectionDropdown(View anchor) {
        androidx.fragment.app.Fragment current = getSupportFragmentManager().findFragmentById(R.id.content);
        if (current instanceof com.vktea.notifications.NotificationsFragment) {
            ((com.vktea.notifications.NotificationsFragment) current).showNotificationsMenu(anchor);
            return;
        }
        if (currentId == R.id.menu_audios && current instanceof com.vktea.ui.AudioFragment) {
            ((com.vktea.ui.AudioFragment) current).showAudioMenu(anchor);
            return;
        }
        if (current instanceof com.vktea.friends.FriendsFragment) {
            ((com.vktea.friends.FriendsFragment) current).showFriendsMenu(anchor);
            return;
        }
        if (current instanceof com.vktea.groups.GroupsFragment) {
            ((com.vktea.groups.GroupsFragment) current).showGroupsMenu(anchor);
            return;
        }
        PopupMenu popup = new PopupMenu(this, anchor);
        popup.getMenu().add(0, -100, 0, R.string.sort_interesting);
        popup.getMenu().add(0, -101, 1, R.string.sort_recent);
        popup.getMenu().add(0, 0, 2, R.string.list_newsfeed);
        popup.getMenu().add(0, -1, 3, R.string.list_recommendations);
        popup.getMenu().add(0, -2, 4, R.string.list_friends);
        popup.getMenu().add(0, -4, 5, R.string.list_photos);
        popup.getMenu().add(0, -5, 6, R.string.list_videos);
        int order = 7;
        for (int i = 0; i < userFeedLists.size(); i++) {
            popup.getMenu().add(0, userFeedLists.keyAt(i), order++, userFeedLists.valueAt(i));
        }
        popup.setOnMenuItemClickListener(item -> {
            int id = item.getItemId();
            if (id == -100 || id == -101) {
                feedSortRecent = id == -101;
                toolbarTitle.setText(item.getTitle());
                if (styleBBottomBar != null) requestStyleBNavigation(R.id.menu_news, true, false);
                else showSection(R.id.menu_news);
                return true;
            }
            feedListId = id;
            toolbarTitle.setText(item.getTitle());
            if (styleBBottomBar != null) requestStyleBNavigation(R.id.menu_news, true, false);
            else showSection(R.id.menu_news);
            return true;
        });
        popup.show();
    }

    private final android.util.SparseArray<String> userFeedLists = new android.util.SparseArray<>();

    private void loadUserFeedLists() {
        final long sessionGeneration = Session.generation();
        com.vktea.api.VKApi.get(this, "newsfeed.getLists", "", new com.vktea.api.VKApi.Callback() {
            @Override
            public void success(org.json.JSONObject response) {
                try {
                    if (isFinishing() || isDestroyed() || sessionGeneration != Session.generation()) return;
                    org.json.JSONArray items = response.getJSONObject("response").getJSONArray("items");
                    android.util.SparseArray<String> fresh = new android.util.SparseArray<>();
                    for (int i = 0; i < items.length(); i++) {
                        org.json.JSONObject l = items.getJSONObject(i);
                        fresh.put((int) l.getLong("id"), l.optString("title", ""));
                    }
                    userFeedLists.clear();
                    for (int i = 0; i < fresh.size(); i++) userFeedLists.put(fresh.keyAt(i), fresh.valueAt(i));
                } catch (Exception ignored) {
                }
            }

            @Override
            public void error(Exception e) {
            }
        });
    }

    private List<MenuEntry> buildMenu() {
        List<MenuEntry> entries = new ArrayList<>();
        entries.add(new MenuEntry(R.id.menu_news, R.drawable.ic_menu_news, R.string.section_news));
        entries.add(new MenuEntry(R.id.menu_feedback, R.drawable.ic_menu_notifications, R.string.section_feedback));
        entries.add(new MenuEntry(R.id.menu_messages, R.drawable.ic_menu_messages, R.string.section_messages));
        entries.add(new MenuEntry(R.id.menu_friends, R.drawable.ic_menu_friends, R.string.section_friends));
        entries.add(new MenuEntry(R.id.menu_groups, R.drawable.ic_menu_communities, R.string.section_groups));
        entries.add(new MenuEntry(R.id.menu_photos, R.drawable.ic_menu_photos, R.string.section_photos));
        entries.add(new MenuEntry(R.id.menu_videos, R.drawable.ic_menu_videos, R.string.section_videos));
        entries.add(new MenuEntry(R.id.menu_audios, R.drawable.ic_menu_music, R.string.section_audios));
        entries.add(new MenuEntry(R.id.menu_games, R.drawable.ic_menu_games, R.string.section_games));
        entries.add(new MenuEntry(R.id.menu_fave, R.drawable.ic_menu_bookmarks, R.string.section_fave));
        entries.add(new MenuEntry(R.id.menu_search, R.drawable.ic_menu_global_search, R.string.section_search));
        entries.add(new MenuEntry(R.id.menu_docs, R.drawable.ic_profile_counter_documents, R.string.section_docs));
        entries.add(new MenuEntry(R.id.menu_settings, R.drawable.ic_menu_settings, R.string.section_settings));
        return entries;
    }

    public void showMenuOrderSettings() {
        com.vktea.menu.MenuOrderDialog.show(this, menu, buildMenu(), ordered -> {
            menuAdapter.applyOrder(ordered);
            com.vktea.menu.MenuOrderPreferences.save(this, menu);
        });
    }

    @Override
    public void onMenuClick(MenuEntry entry) {
        drawer.closeDrawers();
        if (styleBBottomBar != null) {
            if (entry.id == R.id.menu_search) {
                styleBNavigationHandler.removeCallbacks(styleBNavigation);
                styleBPendingDestination = 0;
                styleBPendingHandoff = false;
                if (artistSearchNavigation != null) {
                    artistSearchNavigation.pending = null;
                    artistSearchNavigation.pendingSimilar = null;
                }
                showSection(entry.id);
            } else requestStyleBNavigation(entry.id, false, false);
        } else showSection(entry.id);
    }

    private void navigateStyleB(int destination) {
        int section = destination == R.id.style_b_nav_feed ? R.id.menu_news
                : destination == R.id.style_b_nav_media ? R.id.menu_audios
                : destination == R.id.style_b_nav_messages ? R.id.menu_messages
                : destination == R.id.style_b_nav_groups ? R.id.menu_groups
                : destination == R.id.style_b_nav_profile ? R.id.style_b_nav_profile
                : destination == R.id.menu_audios ? R.id.menu_audios : 0;
        if (section != 0) requestStyleBNavigation(section, false, false);
    }

    /** Post outside FragmentManager callbacks: draining a manager from its own transaction is illegal. */
    private void requestStyleBNavigation(int destination, boolean force, boolean handoff) {
        if (!handoff && artistSearchNavigation != null) {
            artistSearchNavigation.pending = null;
            artistSearchNavigation.pendingSimilar = null;
        }
        styleBPendingDestination = destination;
        styleBPendingForce = force;
        styleBPendingHandoff = handoff;
        styleBNavigationHandler.removeCallbacks(styleBNavigation);
        styleBNavigationHandler.post(styleBNavigation);
    }

    private void runStyleBNavigation() {
        if (isFinishing() || isDestroyed() || styleBBottomBar == null || styleBPendingDestination == 0) return;
        androidx.fragment.app.FragmentManager manager = getSupportFragmentManager();
        if (manager.isStateSaved()) return; // onPostResume will retry without losing the destination.
        int destination = styleBPendingDestination;
        boolean force = styleBPendingForce, handoff = styleBPendingHandoff;
        styleBPendingDestination = 0;
        styleBPendingHandoff = false;
        manager.executePendingTransactions();
        androidx.fragment.app.Fragment current = manager.findFragmentById(R.id.content);
        if (destination == R.id.style_b_nav_profile) {
            if (isOwnProfile(current)) return;
            if (manager.getBackStackEntryCount() > 0) {
                manager.popBackStackImmediate(null, androidx.fragment.app.FragmentManager.POP_BACK_STACK_INCLUSIVE);
                if (isOwnProfile(manager.findFragmentById(R.id.content))) return;
            }
            openOwnProfile();
            return;
        }
        if (manager.getBackStackEntryCount() > 0) {
            manager.popBackStackImmediate(null, androidx.fragment.app.FragmentManager.POP_BACK_STACK_INCLUSIVE);
        }
        if (handoff) {
            deliverArtistSearchNow();
            return;
        }
        int section = destination;
        current = manager.findFragmentById(R.id.content);
        boolean alreadyShowing = section == R.id.menu_news && current instanceof com.vktea.feed.NewsFeedFragment
                || section == R.id.menu_videos && current instanceof com.vktea.videos.VideosFragment
                || section == R.id.menu_messages && current instanceof com.vktea.msg.DialogsFragment
                || section == R.id.menu_groups && current instanceof com.vktea.groups.GroupsFragment
                || section == R.id.menu_audios && current instanceof com.vktea.ui.AudioFragment;
        if (alreadyShowing && !force) updateContentTitle();
        else showSection(section);
    }

    private boolean isOwnProfile(@androidx.annotation.Nullable androidx.fragment.app.Fragment fragment) {
        return fragment instanceof com.vktea.feed.ProfileFragment && fragment.getArguments() != null
                && String.valueOf(fragment.getArguments().getLong("user_id")).equals(Session.getUserId(this));
    }

    private void showSection(int menuId) {
        showSection(menuId, null);
    }

    private void showSection(int menuId, @androidx.annotation.Nullable com.vktea.ui.AudioFragment artistSearch) {
        if (styleBBottomBar != null && menuId == R.id.menu_search) {
            startActivity(new Intent(this, com.vktea.search.SearchActivity.class));
            return;
        }
        for (MenuEntry entry : menu) {
            if (entry.id == menuId) {
                currentId = menuId;
                if (styleBBottomBar != null) styleBBottomBar.setSelectedSection(menuId);
                toolbarTitle.setText(menuId == R.id.menu_audios ? R.string.audio_my_music : entry.titleRes);
                menuAdapter.setSelectedId(menuId);
                androidx.fragment.app.Fragment fragment;
                if (menuId == R.id.menu_settings) {
                    fragment = new com.vktea.ui.SettingsFragment();
                } else if (menuId == R.id.menu_news) {
                    fragment = com.vktea.feed.NewsFeedFragment.newInstance(feedListId, feedSortRecent);
                } else if (menuId == R.id.menu_messages) {
                    fragment = new com.vktea.msg.DialogsFragment();
                } else if (menuId == R.id.menu_audios) {
                    fragment = artistSearch != null ? artistSearch : new com.vktea.ui.AudioFragment();
                } else if (menuId == R.id.menu_friends) {
                    fragment = new com.vktea.friends.FriendsFragment();
                } else if (menuId == R.id.menu_groups) {
                    fragment = new com.vktea.groups.GroupsFragment();
                } else if (menuId == R.id.menu_feedback) {
                    fragment = new com.vktea.notifications.NotificationsFragment();
                } else if (menuId == R.id.menu_docs) {
                    fragment = new com.vktea.documents.DocumentsFragment();
                } else if (menuId == R.id.menu_photos) {
                    fragment = new com.vktea.photos.PhotosFragment();
                } else if (menuId == R.id.menu_videos) {
                    fragment = new com.vktea.videos.VideosFragment();
                } else if (menuId == R.id.menu_fave) {
                    fragment = new com.vktea.fave.FaveFragment();
                } else if (menuId == R.id.menu_search) {
                    startActivity(new Intent(this, com.vktea.search.SearchActivity.class));
                    return;
                } else {
                    fragment = PlaceholderFragment.newInstance(getString(entry.titleRes), entry.iconRes);
                }
                androidx.fragment.app.FragmentTransaction transaction = getSupportFragmentManager()
                        .beginTransaction().replace(R.id.content, fragment);
                if (artistSearch != null) transaction.commitNow(); else transaction.commit();
                return;
            }
        }
    }

    public void openFragment(androidx.fragment.app.Fragment fragment, int titleRes) {
        getSupportFragmentManager()
                .beginTransaction()
                .replace(R.id.content, fragment)
                .addToBackStack(null)
                .commit();
        toolbarTitle.setText(titleRes);
        drawer.closeDrawers();
    }

    /** Первый запуск после установки новой версии - подтверждаем пользователю результат. */
    private void announceUpdateIfInstalled() {
        android.content.SharedPreferences prefs =
                getSharedPreferences("updates", MODE_PRIVATE);
        String seen = prefs.getString("last_version", "");
        String current = com.vktea.BuildConfig.VERSION_NAME;
        if (!current.equals(seen)) {
            prefs.edit().putString("last_version", current).apply();
            android.app.NotificationManager manager = (android.app.NotificationManager)
                    getSystemService(NOTIFICATION_SERVICE);
            if (manager != null) manager.cancel(com.vktea.updates.UpdateInstaller.NOTIFICATION_ID);
            if (!seen.isEmpty()) {
                Toast.makeText(this, getString(R.string.update_installed, current),
                        Toast.LENGTH_LONG).show();
            }
        }
    }

    public void checkForUpdatesPublic() {
        checkForUpdates(true);
    }

    private void checkForUpdates(boolean manual) {
        com.vktea.updates.UpdateChecker.check(this, new com.vktea.updates.UpdateChecker.Callback() {
            @Override
            public void onUpdateAvailable(String version, String apkUrl, String notes, long apkSize) {
                runOnUiThread(() -> showUpdateDialog(version, apkUrl, notes, apkSize));
            }

            @Override
            public void onUpToDate() {
                if (manual) {
                    runOnUiThread(() -> Toast.makeText(MainActivity.this,
                            R.string.update_up_to_date, Toast.LENGTH_SHORT).show());
                }
            }

            @Override
            public void onError(Exception e) {
                if (manual) {
                    runOnUiThread(() -> Toast.makeText(MainActivity.this,
                            R.string.update_check_failed, Toast.LENGTH_SHORT).show());
                }
            }
        });
    }

    private void showUpdateDialog(String version, String apkUrl, String notes, long apkSize) {
        String message = getString(R.string.update_version_line, version);
        if (notes != null && !notes.isEmpty()) {
            message += "\n\n" + notes;
        }
        new androidx.appcompat.app.AlertDialog.Builder(this)
                .setTitle(R.string.update_available)
                .setMessage(com.vktea.updates.ChangelogFormatter.format(message))
                .setPositiveButton(R.string.update_now,
                        (d, w) -> com.vktea.updates.UpdateInstaller.downloadAndInstall(this, apkUrl, apkSize))
                .setNegativeButton(R.string.update_later, null)
                .show();
    }

    public void onMenuHeaderClick() {
        if (styleBBottomBar != null) {
            drawer.closeDrawers();
            requestStyleBNavigation(R.id.style_b_nav_profile, false, false);
            return;
        }
        openOwnProfile();
    }

    private void openOwnProfile() {
        String uid = Session.getUserId(this);
        if (uid != null) {
            openFragment(com.vktea.feed.ProfileFragment.newInstance(Long.parseLong(uid)),
                    R.string.profile_title);
        }
    }
}
