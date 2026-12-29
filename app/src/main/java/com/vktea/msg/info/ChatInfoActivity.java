package com.vktea.msg.info;

import android.content.Intent;
import android.content.SharedPreferences;
import android.os.Bundle;
import android.text.format.DateUtils;
import android.view.Menu;
import android.view.MenuItem;
import android.view.View;
import android.view.ViewGroup;
import android.view.inputmethod.InputMethodManager;
import android.widget.EditText;
import android.widget.ImageView;
import android.widget.ProgressBar;
import android.widget.TextView;
import android.widget.Toast;

import androidx.annotation.NonNull;
import androidx.appcompat.app.ActionBar;
import androidx.appcompat.app.AlertDialog;
import androidx.fragment.app.Fragment;
import androidx.fragment.app.FragmentActivity;
import androidx.recyclerview.widget.LinearLayoutManager;
import androidx.recyclerview.widget.RecyclerView;
import androidx.viewpager2.adapter.FragmentStateAdapter;
import androidx.viewpager2.widget.ViewPager2;

import com.google.android.material.appbar.MaterialToolbar;
import com.google.android.material.tabs.TabLayout;
import com.google.android.material.tabs.TabLayoutMediator;
import com.vktea.MainActivity;
import com.vktea.R;
import com.vktea.auth.Session;
import com.vktea.friends.Friend;
import com.vktea.friends.FriendsRepository;
import com.vktea.msg.info.ChatInfoError.Hint;
import com.vktea.msg.info.ChatInfoModels.ChatInfo;
import com.vktea.msg.info.ChatInfoModels.Member;
import com.vktea.msg.info.ChatInfoModels.Members;
import com.vktea.msg.info.ChatInfoModels.Person;
import com.vktea.ui.AppearanceSettings;
import com.vktea.ui.StyleBCards;
import com.vktea.ui.TeaActivity;
import com.vktea.util.RecyclerSteady;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Objects;

/**
 * Экран беседы. Классическая тема повторяет список Coffee (название, уведомления,
 * вложения, участники), современная показывает вкладки с участниками и вложениями.
 */
public class ChatInfoActivity extends TeaActivity implements ChatMembersFragment.Host, ChatMaterialsFragment.Source {
    public static final String EXTRA_PEER_ID = "peer_id";
    public static final String EXTRA_TITLE = "title";

    private static final String NOTIFY_PREFS = "notify";
    private static final int TAB_MEMBERS = 0, TAB_PHOTOS = 1, TAB_VIDEOS = 2, TAB_LINKS = 3, TAB_FILES = 4, TAB_AUDIO = 5;
    private static final int[] CHAT_TABS = {TAB_MEMBERS, TAB_PHOTOS, TAB_VIDEOS, TAB_LINKS, TAB_FILES, TAB_AUDIO};
    private static final int[] PRIVATE_TABS = {TAB_PHOTOS, TAB_VIDEOS, TAB_LINKS, TAB_FILES, TAB_AUDIO};
    private static final int MENU_SEARCH = 1, MENU_ADD = 2, MENU_SOUND = 3, MENU_DND = 4, MENU_LEAVE = 5;

    private long peerId, me, sessionGeneration, loadGeneration;
    private boolean chat, modern, left, loaded, loading, busy, sessionEnded, self;
    private String sessionUser;
    private String title = "";
    private ChatInfoRepository repository;
    private FriendsRepository friends;
    private FriendsRepository.Request friendsRequest;
    private List<Friend> friendCache;
    private ChatInfo info;
    private Members members;
    private ChatInfoAdapter adapter;
    private ViewPager2 pager;
    private Runnable membersListener;
    private EditText nameView;
    private TextView subtitleView;
    private ImageView photoView;
    private TextView modernState;
    private View progressView, retryView;
    private TextView stateView;
    private AlertDialog picker;
    private final Runnable sessionUpdates = this::onSessionChanged;

    /** Границы для офлайн-проверок: репозиторий и переходы подменяются без сети. */
    protected ChatInfoRepository createRepository() { return ChatInfoRepository.create(this); }
    protected FriendsRepository createFriendsRepository() { return FriendsRepository.create(this); }
    /** Вкладки вложений пользуются тем же репозиторием, что и сам экран. */
    @Override public ChatInfoRepository materialsRepository() { return repository; }
    protected void openAttachments() {
        startActivity(new Intent(this, ChatAttachmentsActivity.class).putExtra(EXTRA_PEER_ID, peerId));
    }
    protected void openSearch() {
        startActivity(new Intent(this, ChatSearchActivity.class)
                .putExtra(EXTRA_PEER_ID, peerId).putExtra(EXTRA_TITLE, title));
    }

    @Override protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        peerId = getIntent().getLongExtra(EXTRA_PEER_ID, 0);
        if (peerId == 0) { finish(); return; }
        chat = peerId >= 2_000_000_000L;
        self = com.vktea.msg.DialogsParser.isSelfChat(this, peerId);
        Session.Snapshot initial = Session.snapshot(this);
        sessionGeneration = initial.generation;
        sessionUser = initial.userId;
        me = parseUser(initial.userId);
        modern = AppearanceSettings.isStyleB(this);
        if (modern) {
            setContentView(R.layout.activity_chat_info_b);
            setupModern();
        } else {
            setContentView(R.layout.activity_chat_info);
            setupClassic();
        }
        MaterialToolbar toolbar = findViewById(R.id.chat_info_toolbar);
        setSupportActionBar(toolbar);
        ActionBar bar = getSupportActionBar();
        if (bar != null) bar.setDisplayHomeAsUpEnabled(true);
        toolbar.setNavigationOnClickListener(v -> finish());
        repository = createRepository();
        Session.addChangeListener(sessionUpdates);
        load();
    }

    private void setupClassic() {
        RecyclerView list = findViewById(R.id.chat_info_list);
        list.setLayoutManager(new LinearLayoutManager(this));
        RecyclerSteady.steady(list);
        adapter = new ChatInfoAdapter(classicListener);
        list.setAdapter(adapter);
        list.addItemDecoration(new ChatCardDecoration(adapter, this));
        progressView = findViewById(R.id.chat_info_progress);
        stateView = findViewById(R.id.chat_info_state);
        retryView = findViewById(R.id.chat_info_retry);
        retryView.setOnClickListener(v -> load());
    }

    private void setupModern() {
        StyleBCards.card(findViewById(R.id.chat_info_header), false, 12, 12);
        // Личка: тап по шапке открывает страницу собеседника, как тап по шапке чата.
        View header = findViewById(R.id.chat_info_header);
        header.setOnClickListener(v -> { if (!chat && !self) openProfile(peerId); });
        photoView = findViewById(R.id.chat_info_photo);
        nameView = findViewById(R.id.chat_info_name);
        subtitleView = findViewById(R.id.chat_info_subtitle);
        nameView.setOnEditorActionListener((view, actionId, event) -> {
            if (!ChatInfoAdapter.done(actionId, event)) return false;
            rename(view.getText().toString().trim());
            return true;
        });
        findViewById(R.id.chat_info_rename).setOnClickListener(v -> {
            nameView.requestFocus();
            nameView.setSelection(nameView.getText().length());
            InputMethodManager keyboard = (InputMethodManager) getSystemService(INPUT_METHOD_SERVICE);
            if (keyboard != null) keyboard.showSoftInput(nameView, InputMethodManager.SHOW_IMPLICIT);
        });
        TabLayout tabs = findViewById(R.id.chat_info_tabs);
        StyleBCards.tabs(tabs);
        final int[] order = chat ? CHAT_TABS : PRIVATE_TABS;
        pager = findViewById(R.id.chat_info_pager);
        pager.setAdapter(new FragmentStateAdapter(this) {
            @NonNull @Override public Fragment createFragment(int position) {
                int tab = order[position];
                return tab == TAB_MEMBERS ? ChatMembersFragment.newInstance(peerId)
                        : ChatMaterialsFragment.newInstance(peerId, materialType(tab));
            }
            @Override public int getItemCount() { return order.length; }
        });
        pager.setOffscreenPageLimit(order.length - 1);
        new TabLayoutMediator(tabs, pager, (tab, position) -> tab.setText(modernTabTitle(order[position]))).attach();
        modernState = new TextView(this);
        modernState.setGravity(android.view.Gravity.CENTER);
        modernState.setTextColor(ChatCardDecoration.attrColor(this, R.attr.teaPostTime));
        modernState.setTextSize(16);
        int pad = Math.round(24 * getResources().getDisplayMetrics().density);
        modernState.setPadding(pad, pad, pad, pad);
        modernState.setLayoutParams(new ViewGroup.MarginLayoutParams(ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT));
        modernState.setVisibility(View.GONE);
        modernState.setOnClickListener(v -> load());
        ((ViewGroup) findViewById(android.R.id.content)).addView(modernState);
    }

    private static String materialType(int tab) {
        switch (tab) {
            case TAB_PHOTOS: return ChatInfoModels.PHOTO;
            case TAB_VIDEOS: return ChatInfoModels.VIDEO;
            case TAB_LINKS: return ChatInfoModels.LINK;
            case TAB_FILES: return ChatInfoModels.FILE;
            default: return ChatInfoModels.AUDIO;
        }
    }

    private static int modernTabTitle(int tab) {
        switch (tab) {
            case TAB_MEMBERS: return R.string.chat_info_tab_members_short;
            case TAB_PHOTOS: return R.string.chat_info_tab_photos_short;
            case TAB_VIDEOS: return R.string.chat_info_tab_videos;
            case TAB_LINKS: return R.string.chat_info_tab_links;
            case TAB_FILES: return R.string.chat_info_tab_files;
            default: return R.string.chat_info_tab_music;
        }
    }

    @Override protected void onDestroy() {
        Session.removeChangeListener(sessionUpdates);
        if (friendsRequest != null) friendsRequest.cancel();
        if (friends != null) friends.close();
        if (repository != null) repository.close();
        if (picker != null) picker.dismiss();
        super.onDestroy();
    }

    // ---- загрузка -------------------------------------------------------------------------------

    private void load() {
        if (!aliveNow() || loading) return;
        loading = true;
        showProgress(true);
        final long request = ++loadGeneration, session = sessionGeneration;
        repository.info(peerId, new ChatInfoRepository.Callback<ChatInfo>() {
            @Override public void success(ChatInfo value) {
                if (!loadAlive(request, session)) return;
                info = value;
                title = value.title == null ? "" : value.title;
                if (chat) loadMembers(request, session);
                else { members = null; left = false; finishLoad(); }
            }
            @Override public void error(ChatInfoError error) {
                if (loadAlive(request, session)) showError(error);
            }
        });
    }

    private void loadMembers(long request, long session) {
        repository.members(peerId, new ChatInfoRepository.Callback<Members>() {
            @Override public void success(Members value) {
                if (!loadAlive(request, session)) return;
                members = value;
                left = value.byId(me) == null;
                finishLoad();
            }
            @Override public void error(ChatInfoError error) {
                if (!loadAlive(request, session)) return;
                // Вышедшему из беседы VK не отдаёт список участников.
                if (error.kind == ChatInfoError.Kind.ACCESS) { members = null; left = true; finishLoad(); return; }
                // Без списка участников беседа всё равно нужна: вложения, поиск и название работают.
                members = null;
                left = !info.member();
                Toast.makeText(ChatInfoActivity.this, errorText(R.string.chat_info_members_failed_code, error),
                        Toast.LENGTH_LONG).show();
                finishLoad();
            }
        });
    }

    private void finishLoad() {
        loading = false;
        showProgress(false);
        loaded = true;
        render();
    }

    private void showError(ChatInfoError error) {
        loading = false;
        showProgress(false);
        if (stateView != null) {
            stateView.setVisibility(View.VISIBLE);
            stateView.setText(errorText(R.string.chat_info_error_load_code, error));
            retryView.setVisibility(View.VISIBLE);
        }
        if (modernState != null) {
            modernState.setText(errorText(R.string.chat_info_error_load_code, error));
            modernState.setVisibility(loaded ? View.GONE : View.VISIBLE);
        }
    }

    private void showProgress(boolean visible) {
        if (progressView != null) progressView.setVisibility(visible ? View.VISIBLE : View.GONE);
        if (visible) {
            if (stateView != null) stateView.setVisibility(View.GONE);
            if (retryView != null) retryView.setVisibility(View.GONE);
        }
        if (modernState != null) modernState.setVisibility(View.GONE);
    }

    private boolean loadAlive(long request, long session) {
        return request == loadGeneration && session == sessionGeneration && aliveNow();
    }

    /** Сессия та же или обновилась для того же аккаунта; чужой аккаунт закрывает экран. */
    private boolean aliveNow() {
        if (sessionEnded || isFinishing() || isDestroyed()) return false;
        Session.Snapshot current = Session.snapshot(this);
        if (current.generation == sessionGeneration) return true;
        boolean sameUser = sessionUser != null && Objects.equals(sessionUser, current.userId)
                && current.token != null && !current.token.isEmpty();
        sessionGeneration = current.generation;
        if (sameUser) return true;
        sessionEnded = true;
        return false;
    }

    private void onSessionChanged() {
        if (!aliveNow()) { finish(); return; }
        load();
    }

    private static long parseUser(String value) {
        try { return Long.parseLong(value == null ? "" : value.trim()); }
        catch (NumberFormatException ignored) { return 0; }
    }

    // ---- отрисовка ------------------------------------------------------------------------------

    private void render() {
        if (info == null) return;
        if (modern) renderModern(); else renderClassic();
        if (modern) invalidateOptionsMenu();
        if (membersListener != null) membersListener.run();
    }

    private void renderClassic() {
        List<ChatInfoAdapter.Row> rows = new ArrayList<>();
        rows.add(ChatInfoAdapter.Row.header());
        if (!left) {
            rows.add(ChatInfoAdapter.Row.title(R.string.chat_info_notifications));
            rows.add(ChatInfoAdapter.Row.sound());
            rows.add(ChatInfoAdapter.Row.dnd());
            rows.add(ChatInfoAdapter.Row.pad());
        }
        rows.add(ChatInfoAdapter.Row.attachments());
        if (!left) {
            rows.add(ChatInfoAdapter.Row.title(R.string.chat_info_members));
            rows.add(ChatInfoAdapter.Row.addMember());
            for (Member member : memberRows()) rows.add(ChatInfoAdapter.Row.member(member));
            rows.add(ChatInfoAdapter.Row.pad());
        }
        rows.add(ChatInfoAdapter.Row.button(chat && left ? R.string.chat_info_return : R.string.chat_info_leave));
        adapter.submit(rows, title, !left, !muted(), dndSummary(), this::canKick, this::caption);
    }

    private void renderModern() {
        if (self) {
            // «Избранное» - диалог с самим собой, но шапка показывает закладку, как список диалогов.
            photoView.setImageResource(R.drawable.ic_favorites);
            photoView.setScaleType(android.widget.ImageView.ScaleType.FIT_CENTER);
            int pad = Math.round(6 * getResources().getDisplayMetrics().density);
            photoView.setPadding(pad, pad, pad, pad);
            photoView.setContentDescription(null);
            nameView.setText(R.string.favorites);
            nameView.setEnabled(false);
            findViewById(R.id.chat_info_rename).setVisibility(View.GONE);
            subtitleView.setVisibility(View.GONE);
            return;
        }
        com.vktea.msg.MessageAvatars.bind(photoView, peerId, info.photo, chat);
        if (!chat) photoView.setContentDescription(getString(R.string.chat_info_profile));
        // Во время ввода поле не трогаем, иначе сотрём то, что набирает пользователь.
        if (!nameView.hasFocus() && !title.contentEquals(nameView.getText())) {
            nameView.setText(title);
            nameView.setSelection(title.length());
        }
        nameView.setEnabled(!left);
        subtitleView.setText(modernSubtitle());
        subtitleView.setVisibility(modernSubtitle().isEmpty() ? View.GONE : View.VISIBLE);
    }

    private String modernSubtitle() {
        if (!chat) return "";
        if (left) return getString(R.string.chat_info_you_left);
        int count = Math.max(members == null ? 0 : members.count, info.membersCount);
        String text = getResources().getQuantityString(R.plurals.chat_info_members_count, count, count);
        if (members != null && members.truncated)
            text += " · " + getString(R.string.chat_info_members_truncated, members.items.size(), count);
        return text;
    }

    private List<Member> memberRows() {
        return members == null ? Collections.<Member>emptyList() : ChatInfoParser.ordered(members).items;
    }

    private String caption(Member member) {
        if (member.owner) return getString(R.string.chat_info_creator);
        if (member.admin) return getString(R.string.chat_info_admin);
        Person inviter = members == null || member.invitedBy <= 0 ? null : members.inviter(member);
        if (inviter == null) return "";
        if (inviter.id == member.id) return getString(R.string.chat_info_creator);
        return getString(inviter.sex == Person.FEMALE ? R.string.chat_info_invited_by_f
                : R.string.chat_info_invited_by_m, inviter.name);
    }

    // ---- права ----------------------------------------------------------------------------------

    private boolean isMember() { return !left; }

    private boolean canKick(Member member) {
        return isMember() && member.id != me && !member.owner
                && (info.owner || info.admin || member.invitedBy == me);
    }

    private boolean canManageAdmin(Member member) {
        return isMember() && info.owner && member.id != me && !member.owner;
    }

    // ---- вкладка участников (современная тема) ---------------------------------------------------

    @Override public boolean ready() { return loaded && !left && members != null; }
    @Override public List<Member> members() { return memberRows(); }
    @Override public String subtitle(Member member) { return caption(member); }
    @Override public boolean actionsAvailable(Member member) { return canKick(member) || canManageAdmin(member); }
    @Override public void showActions(Member member) { showMemberActions(member); }
    @Override public void watch(Runnable listener) { membersListener = listener; }
    @Override public void unwatch(Runnable listener) { if (membersListener == listener) membersListener = null; }

    @Override public void openProfile(long userId) {
        if (userId == 0) return;
        startActivity(new Intent(this, MainActivity.class).putExtra(MainActivity.EXTRA_OPEN_PROFILE, userId));
    }

    // ---- список классической темы ----------------------------------------------------------------

    private final ChatInfoAdapter.Listener classicListener = new ChatInfoAdapter.Listener() {
        @Override public void onRename(String value) { rename(value); }
        @Override public void onSoundChanged(boolean sound) { setSound(sound); }
        @Override public void onDndClicked() { showDndDialog(); }
        @Override public void onAttachmentsClicked() { openAttachments(); }
        @Override public void onAddMemberClicked() { showMemberPicker(); }
        @Override public void onMemberClicked(Member member) { openProfile(member.id); }
        @Override public boolean onMemberLongClicked(Member member) {
            if (!actionsAvailable(member)) return false;
            showMemberActions(member);
            return true;
        }
        @Override public void onRemoveMemberClicked(Member member) { confirmKick(member); }
        @Override public void onButtonClicked() { confirmLeaveButton(); }
    };

    // ---- меню современной темы -------------------------------------------------------------------

    @Override public boolean onCreateOptionsMenu(Menu menu) {
        if (!modern) return false;
        menu.add(Menu.NONE, MENU_SEARCH, 0, R.string.chat_info_search)
                .setIcon(R.drawable.ic_menu_search).setShowAsAction(MenuItem.SHOW_AS_ACTION_IF_ROOM);
        if (chat && !left) {
            menu.add(Menu.NONE, MENU_ADD, 1, R.string.chat_info_add_member);
            menu.add(Menu.NONE, MENU_SOUND, 2, R.string.chat_info_sound).setCheckable(true);
            menu.add(Menu.NONE, MENU_DND, 3, R.string.chat_info_dnd);
        }
        menu.add(Menu.NONE, MENU_LEAVE, 4, chat && left ? R.string.chat_info_return : R.string.chat_info_leave);
        return true;
    }

    @Override public boolean onPrepareOptionsMenu(Menu menu) {
        MenuItem sound = menu.findItem(MENU_SOUND);
        if (sound != null) sound.setChecked(!muted());
        MenuItem add = menu.findItem(MENU_ADD);
        if (add != null) add.setVisible(chat && !left);
        MenuItem dnd = menu.findItem(MENU_DND);
        if (dnd != null) dnd.setVisible(chat && !left);
        MenuItem leave = menu.findItem(MENU_LEAVE);
        if (leave != null) {
            leave.setVisible(chat);
            leave.setTitle(chat && left ? R.string.chat_info_return : R.string.chat_info_leave);
        }
        return true;
    }

    @Override public boolean onOptionsItemSelected(MenuItem item) {
        if (!aliveNow()) return false;
        switch (item.getItemId()) {
            case MENU_SEARCH: openSearch(); return true;
            case MENU_ADD: showMemberPicker(); return true;
            case MENU_SOUND: setSound(!muted()); return true;
            case MENU_DND: showDndDialog(); return true;
            case MENU_LEAVE: confirmLeaveButton(); return true;
            case android.R.id.home: finish(); return true;
            default: return super.onOptionsItemSelected(item);
        }
    }

    // ---- действия -------------------------------------------------------------------------------

    private boolean begin() {
        if (!aliveNow()) return false;
        if (busy) return false;
        busy = true;
        return true;
    }

    private boolean actionAlive(long session) { return session == sessionGeneration && aliveNow(); }

    private void rename(String value) {
        if (!chat || left || value.isEmpty() || value.equals(title) || !begin()) return;
        final long session = sessionGeneration;
        repository.rename(peerId, value, new ChatInfoRepository.Callback<Boolean>() {
            @Override public void success(Boolean ok) {
                if (!actionAlive(session)) return;
                busy = false;
                title = value;
                Toast.makeText(ChatInfoActivity.this, R.string.chat_info_title_saved, Toast.LENGTH_SHORT).show();
                render();
            }
            @Override public void error(ChatInfoError error) {
                if (!actionAlive(session)) return;
                busy = false;
                toastError(R.string.chat_info_rename_failed, error);
            }
        });
    }

    private void setSound(boolean sound) {
        if (!aliveNow()) return;
        notifyPrefs().edit().putBoolean("mute" + peerId, !sound).apply();
        render();
        applyMute();
    }

    private void applyMute() {
        if (!begin()) return;
        final long session = sessionGeneration;
        final long until = activeDnd();
        repository.mute(peerId, !muted(), until == Long.MAX_VALUE ? -1 : until, new ChatInfoRepository.Callback<Boolean>() {
            @Override public void success(Boolean ok) { if (actionAlive(session)) busy = false; }
            @Override public void error(ChatInfoError error) {
                if (!actionAlive(session)) return;
                busy = false;
                toastError(R.string.chat_info_action_failed, error);
            }
        });
    }

    private void showDndDialog() {
        if (!aliveNow()) return;
        if (activeDnd() != 0) {
            new AlertDialog.Builder(this).setTitle(R.string.chat_info_dnd_cancel)
                    .setPositiveButton(R.string.chat_info_yes, (dialog, which) -> {
                        if (!aliveNow()) return;
                        notifyPrefs().edit().putLong("dnd" + peerId, 0L).apply();
                        render();
                        applyMute();
                    })
                    .setNegativeButton(R.string.chat_info_no, null).show();
            return;
        }
        String[] options = getResources().getStringArray(R.array.chat_info_dnd_options);
        new AlertDialog.Builder(this).setItems(options, (dialog, which) -> {
            if (!aliveNow()) return;
            long now = System.currentTimeMillis() / 1000L;
            long until = which == 0 ? now + 3600 : which == 1 ? now + 86400 : which == 2 ? now + 604800 : Long.MAX_VALUE;
            notifyPrefs().edit().putLong("dnd" + peerId, until).apply();
            render();
            applyMute();
        }).show();
    }

    private SharedPreferences notifyPrefs() { return getSharedPreferences(NOTIFY_PREFS, MODE_PRIVATE); }

    private boolean muted() { return notifyPrefs().getBoolean("mute" + peerId, false); }

    /** Срок режима «Не беспокоить» в секундах: 0 - выключен, Long.MAX_VALUE - навсегда. */
    private long activeDnd() {
        long until = notifyPrefs().getLong("dnd" + peerId, 0L);
        return until == Long.MAX_VALUE || until > System.currentTimeMillis() / 1000L ? until : 0L;
    }

    private String dndSummary() {
        long until = activeDnd();
        if (until == 0L) return "";
        if (until == Long.MAX_VALUE) return getString(R.string.chat_info_dnd_summary_forever);
        return getString(R.string.chat_info_dnd_summary_until, DateUtils.formatDateTime(this, until * 1000L,
                DateUtils.FORMAT_SHOW_DATE | DateUtils.FORMAT_SHOW_TIME | DateUtils.FORMAT_ABBREV_ALL));
    }

    private void showMemberActions(Member member) {
        if (!aliveNow()) return;
        List<Integer> labels = new ArrayList<>();
        List<Runnable> actions = new ArrayList<>();
        labels.add(R.string.chat_info_profile);
        actions.add(() -> openProfile(member.id));
        if (canManageAdmin(member)) {
            labels.add(member.admin ? R.string.chat_info_demote : R.string.chat_info_promote);
            actions.add(() -> setAdmin(member, !member.admin));
        }
        if (canKick(member)) {
            labels.add(R.string.chat_info_kick);
            actions.add(() -> confirmKick(member));
        }
        CharSequence[] items = new CharSequence[labels.size()];
        for (int index = 0; index < items.length; index++) items[index] = getString(labels.get(index));
        new AlertDialog.Builder(this).setTitle(member.name).setItems(items, (dialog, which) -> {
            if (aliveNow() && which >= 0 && which < actions.size()) actions.get(which).run();
        }).show();
    }

    private void confirmKick(Member member) {
        if (!aliveNow()) return;
        new AlertDialog.Builder(this).setMessage(R.string.chat_info_kick_confirm)
                .setPositiveButton(R.string.chat_info_yes, (dialog, which) -> kick(member))
                .setNegativeButton(R.string.chat_info_no, null).show();
    }

    private void confirmLeaveButton() {
        if (!aliveNow() || !chat) return;
        if (left) { invite(me); return; }
        new AlertDialog.Builder(this).setMessage(R.string.chat_info_leave_confirm)
                .setPositiveButton(R.string.chat_info_yes, (dialog, which) -> kick(null))
                .setNegativeButton(R.string.chat_info_no, null).show();
    }

    private void kick(Member member) {
        final long target = member == null ? me : member.id;
        final int done = member == null ? 0 : R.string.chat_info_member_removed;
        if (!begin()) return;
        final long session = sessionGeneration;
        repository.remove(peerId, target, new ChatInfoRepository.Callback<Boolean>() {
            @Override public void success(Boolean ok) {
                if (!actionAlive(session)) return;
                busy = false;
                if (done != 0) Toast.makeText(ChatInfoActivity.this, done, Toast.LENGTH_SHORT).show();
                load();
            }
            @Override public void error(ChatInfoError error) {
                if (!actionAlive(session)) return;
                busy = false;
                toastError(R.string.chat_info_kick_failed, error);
            }
        });
    }

    private void invite(long userId) {
        if (userId == 0 || !begin()) return;
        final long session = sessionGeneration;
        repository.invite(peerId, userId, new ChatInfoRepository.Callback<Boolean>() {
            @Override public void success(Boolean ok) {
                if (!actionAlive(session)) return;
                busy = false;
                Toast.makeText(ChatInfoActivity.this, R.string.chat_info_member_added, Toast.LENGTH_SHORT).show();
                load();
            }
            @Override public void error(ChatInfoError error) {
                if (!actionAlive(session)) return;
                busy = false;
                if (error.hint == Hint.ALREADY_LEFT) dialog(R.string.chat_info_invite_error_left);
                else if (error.hint == Hint.ALREADY_IN) dialog(R.string.chat_info_invite_error_already_in);
                else if (error.kind == ChatInfoError.Kind.ACCESS) dialog(R.string.chat_info_no_rights);
                else toastError(R.string.chat_info_invite_failed, error);
            }
        });
    }

    private void setAdmin(Member member, boolean admin) {
        if (!begin()) return;
        final long session = sessionGeneration;
        repository.setAdmin(peerId, member.id, admin, new ChatInfoRepository.Callback<Boolean>() {
            @Override public void success(Boolean ok) {
                if (!actionAlive(session)) return;
                busy = false;
                load();
            }
            @Override public void error(ChatInfoError error) {
                if (!actionAlive(session)) return;
                busy = false;
                toastError(R.string.chat_info_promote_failed, error);
            }
        });
    }

    private void dialog(int message) {
        new AlertDialog.Builder(this).setTitle(R.string.chat_info_error).setMessage(message)
                .setPositiveButton(android.R.string.ok, null).show();
    }

    private String errorText(int withCode, ChatInfoError error) {
        if (error.apiCode > 0) return getString(withCode, error.apiCode);
        switch (error.kind) {
            case NETWORK: return getString(R.string.chat_info_error_network);
            case AUTH: return getString(R.string.chat_info_error_auth);
            case ACCESS: return getString(R.string.chat_info_error_access);
            default: return getString(R.string.chat_info_action_failed_plain);
        }
    }

    private void toastError(int withCode, ChatInfoError error) {
        Toast.makeText(this, errorText(withCode, error), Toast.LENGTH_LONG).show();
    }

    // ---- добавление участника --------------------------------------------------------------------

    private void showMemberPicker() {
        if (!aliveNow() || !isMember() || picker != null) return;
        RecyclerView list = new RecyclerView(this);
        list.setLayoutManager(new LinearLayoutManager(this));
        ProgressBar progress = new ProgressBar(this);
        TextView message = new TextView(this);
        message.setGravity(android.view.Gravity.CENTER);
        message.setTextColor(ChatCardDecoration.attrColor(this, R.attr.teaPostTime));
        message.setVisibility(View.GONE);
        android.widget.FrameLayout content = new android.widget.FrameLayout(this);
        content.addView(list, new android.widget.FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT));
        android.widget.FrameLayout.LayoutParams center = new android.widget.FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT, android.view.Gravity.CENTER);
        content.addView(progress, center);
        content.addView(message, new android.widget.FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT, android.view.Gravity.CENTER));
        int pad = Math.round(20 * getResources().getDisplayMetrics().density);
        content.setPadding(pad, pad / 2, pad, pad);
        picker = new AlertDialog.Builder(this).setTitle(R.string.chat_info_pick_title).setView(content).create();
        picker.setOnDismissListener(dialog -> {
            picker = null;
            if (friendsRequest != null) { friendsRequest.cancel(); friendsRequest = null; }
        });
        picker.show();
        renderPicker(list, message, progress);
    }

    private void renderPicker(RecyclerView list, TextView message, ProgressBar progress) {
        if (friendCache != null) {
            List<Friend> candidates = new ArrayList<>();
            for (Friend friend : friendCache)
                if (members == null || members.byId(friend.id) == null) candidates.add(friend);
            progress.setVisibility(View.GONE);
            if (candidates.isEmpty()) {
                message.setText(R.string.chat_info_pick_empty);
                message.setVisibility(View.VISIBLE);
            }
            list.setAdapter(new ChatPickAdapter(candidates, friend -> {
                if (picker != null) picker.dismiss();
                invite(friend.id);
            }));
            return;
        }
        progress.setVisibility(View.VISIBLE);
        if (friends == null) friends = createFriendsRepository();
        friendsRequest = friends.load(new FriendsRepository.Callback<List<Friend>>() {
            @Override public void success(List<Friend> value) {
                friendsRequest = null;
                if (picker == null || !aliveNow()) return;
                friendCache = value;
                renderPicker(list, message, progress);
            }
            @Override public void error(com.vktea.friends.FriendsError error) {
                friendsRequest = null;
                if (picker == null) return;
                progress.setVisibility(View.GONE);
                message.setText(R.string.chat_info_pick_failed);
                message.setVisibility(View.VISIBLE);
            }
        });
    }

    /** Список друзей для приглашения: те, кого ещё нет в беседе. */
    static final class ChatPickAdapter extends RecyclerView.Adapter<ChatInfoAdapter.MemberHolder> {
        interface Pick { void onPick(Friend friend); }

        private final List<Friend> friends;
        private final Pick pick;

        ChatPickAdapter(List<Friend> friends, Pick pick) { this.friends = friends; this.pick = pick; }

        @Override public int getItemCount() { return friends.size(); }

        @NonNull @Override public ChatInfoAdapter.MemberHolder onCreateViewHolder(@NonNull ViewGroup parent, int viewType) {
            return new ChatInfoAdapter.MemberHolder(android.view.LayoutInflater.from(parent.getContext())
                    .inflate(R.layout.item_chat_member, parent, false));
        }

        @Override public void onBindViewHolder(@NonNull ChatInfoAdapter.MemberHolder holder, int position) {
            Friend friend = friends.get(position);
            holder.bind(new Member(friend.id, friend.name, friend.photo, false, false, friend.online, 0), member -> false,
                    member -> "", new ChatInfoAdapter.Listener() {
                        @Override public void onRename(String value) { }
                        @Override public void onSoundChanged(boolean sound) { }
                        @Override public void onDndClicked() { }
                        @Override public void onAttachmentsClicked() { }
                        @Override public void onAddMemberClicked() { }
                        @Override public void onMemberClicked(Member member) { pick.onPick(friend); }
                        @Override public boolean onMemberLongClicked(Member member) { return false; }
                        @Override public void onRemoveMemberClicked(Member member) { }
                        @Override public void onButtonClicked() { }
                    });
        }
    }
}
