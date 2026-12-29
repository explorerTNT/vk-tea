package com.vktea.msg;

import android.os.Bundle;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.fragment.app.Fragment;
import androidx.lifecycle.Lifecycle;
import androidx.recyclerview.widget.LinearLayoutManager;
import androidx.recyclerview.widget.RecyclerView;
import androidx.swiperefreshlayout.widget.SwipeRefreshLayout;

import com.vktea.R;
import com.vktea.api.VKApi;
import com.vktea.auth.Session;

import org.json.JSONArray;
import org.json.JSONObject;

import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.Objects;

public class DialogsFragment extends Fragment {
    private DialogsAdapter adapter;
    private SwipeRefreshLayout refresh;
    private int generation;
    private boolean startedOnce;
    private boolean loading;
    private boolean livePending;
    private final MessageLongPoll.Listener liveUpdates = this::onLiveMessagesChanged;
    private final Runnable sessionUpdates = this::onSessionChanged;
    private long sessionGeneration;
    @Nullable private String sessionUser;
    private boolean sessionRevoked;
    private DialogsSnapshotStore snapshotStore;
    private View offlineNotice;
    private boolean hasFreshNetwork;
    private List<Dialog> safeRows = new java.util.ArrayList<>();
    private boolean hasSafeRows;
    private long safeSavedAt;

    @Override public void onCreate(@Nullable Bundle state) {
        super.onCreate(state);
        Session.Snapshot initial = Session.snapshot(requireContext());
        sessionGeneration = initial.generation;
        sessionUser = initial.userId;
        sessionRevoked = initial.token == null || initial.token.isEmpty();
        snapshotStore = createSnapshotStore();
        Session.addChangeListener(sessionUpdates);
    }

    /** Discard rows only across accounts; token refresh may retain the same user's snapshot. */
    private boolean synchronizeSession() {
        Session.Snapshot current = Session.snapshot(requireContext());
        if (current.generation == sessionGeneration) return false;
        boolean changedUser = !Objects.equals(sessionUser, current.userId) || current.token == null || current.token.isEmpty();
        sessionGeneration = current.generation;
        sessionUser = current.userId;
        sessionRevoked = current.token == null || current.token.isEmpty();
        ++generation;
        loading = false;
        livePending = false;
        if (refresh != null) refresh.setRefreshing(false);
        if (changedUser) {
            if (adapter != null) adapter.clear();
            hasFreshNetwork = false;
            safeRows.clear();
            hasSafeRows = false;
            safeSavedAt = 0;
            setOffline(false);
            DialogsParser.setSelfId(0);
        }
        return true;
    }

    private void onSessionChanged() {
        if (!isAdded() || !synchronizeSession()) return;
        if (!sessionRevoked && adapter != null) restoreSnapshot();
        if (adapter != null && getView() != null && getLifecycle().getCurrentState().isAtLeast(Lifecycle.State.STARTED)
                && !sessionRevoked) load();
    }

    protected void onLiveMessagesChanged() {
        if (loading) livePending = true;
        else load();
    }

    @Override public void onStart() {
        super.onStart();
        boolean changedSession = synchronizeSession();
        subscribeLiveUpdates();
        if (!sessionRevoked && (startedOnce || changedSession)) load();
        startedOnce = true;
    }

    @Override public void onStop() {
        unsubscribeLiveUpdates();
        livePending = false;
        super.onStop();
    }

    protected void subscribeLiveUpdates() { MessageLongPoll.get(requireContext()).addListener(liveUpdates); }
    protected void unsubscribeLiveUpdates() { MessageLongPoll.get(requireContext()).removeListener(liveUpdates); }

    @Nullable
    @Override
    public View onCreateView(@NonNull LayoutInflater inflater, @Nullable ViewGroup container, @Nullable Bundle state) {
        return inflater.inflate(R.layout.fragment_dialogs, container, false);
    }

    @Override
    public void onViewCreated(@NonNull View view, @Nullable Bundle state) {
        super.onViewCreated(view, state);
        refresh = view.findViewById(R.id.dialogs_refresh);
        offlineNotice = view.findViewById(R.id.dialogs_offline_notice);
        RecyclerView list = view.findViewById(R.id.dialogs_list);
        if (com.vktea.ui.AppearanceSettings.isStyleB(requireContext())) {
            list.setBackgroundColor(com.vktea.ui.TeaColors.get(requireContext(), R.color.page_background));
            list.setClipToPadding(false);
            list.setPadding(0, Math.round(8 * getResources().getDisplayMetrics().density), 0,
                    Math.round(8 * getResources().getDisplayMetrics().density));
        }
        list.setLayoutManager(new LinearLayoutManager(requireContext()));
        adapter = new DialogsAdapter();
        adapter.setPrivacyListener(this::onDialogLongPressed);
        list.setAdapter(adapter);
        com.vktea.util.RecyclerSteady.steady(list);
        refresh.setOnRefreshListener(this::load);
        restoreSnapshot();
        load();
    }

    protected DialogsSnapshotStore createSnapshotStore() { return new AsyncDialogsSnapshotStore(requireContext()); }

    /** Долгое нажатие на диалог: в классике Coffee предлагало действия списком, в современной теме сразу приватность. */
    private void onDialogLongPressed(Dialog dialog) {
        if (!isAdded()) return;
        if (Session.generation() != sessionGeneration) { onSessionChanged(); return; }
        if (sessionRevoked) return;
        if (!com.vktea.ui.AppearanceSettings.isStyleB(requireContext())) {
            String name = dialog.title == null || dialog.title.trim().isEmpty()
                    ? getString(R.string.chat_search_title) : dialog.title.trim();
            // Coffee DialogHolder: поиск, чтение, очистка истории; приватность остаётся нашей настройкой.
            new androidx.appcompat.app.AlertDialog.Builder(requireContext())
                    .setItems(new String[]{getString(R.string.chat_search_in_dialog, name),
                            getString(R.string.dialog_action_read),
                            getString(R.string.dialog_action_clear),
                            getString(R.string.chat_privacy)}, (menu, which) -> {
                        if (!isAdded()) return;
                        if (Session.generation() != sessionGeneration) { onSessionChanged(); return; }
                        if (which == 0) openChatSearch(dialog);
                        else if (which == 1) markDialogRead(dialog);
                        else if (which == 2) confirmClearDialog(dialog);
                        else if (!sessionRevoked)
                            ChatPrivacyDialog.show(requireContext(), sessionUser, sessionGeneration, dialog.peerId);
                    })
                    .show();
            return;
        }
        ChatPrivacyDialog.show(requireContext(), sessionUser, sessionGeneration, dialog.peerId);
    }

    /** Отмечает переписку прочитанной на сервере, чтобы счётчик не возвращался в других приложениях. */
    protected void markDialogRead(Dialog dialog) {
        runDialogAction("messages.markAsRead", "peer_id=" + dialog.peerId, this::load);
    }

    private void confirmClearDialog(Dialog dialog) {
        if (!isAdded()) return;
        new androidx.appcompat.app.AlertDialog.Builder(requireContext())
                .setTitle(R.string.dialog_action_clear_title)
                .setMessage(R.string.dialog_action_clear_confirm)
                .setPositiveButton(R.string.ok, (confirm, which) -> {
                    if (!isAdded()) return;
                    runDialogAction("messages.deleteConversation", "peer_id=" + dialog.peerId, this::load);
                })
                .setNegativeButton(android.R.string.cancel, null)
                .show();
    }

    /** Изменение в переписке: один запрос, без повторов; список обновляется только после ответа сервера. */
    protected void runDialogAction(String method, String params, Runnable onSuccess) {
        VKApi.mutate(requireContext(), method, params, new VKApi.Callback() {
            @Override public void success(org.json.JSONObject response) {
                if (!isAdded()) return;
                onSuccess.run();
            }

            @Override public void error(Exception e) {
                if (!isAdded()) return;
                android.widget.Toast.makeText(requireContext(), R.string.dialog_action_failed,
                        android.widget.Toast.LENGTH_SHORT).show();
            }
        });
    }

    /** Граница для офлайн-проверок: поиск по чату открывается без сети. */
    protected void openChatSearch(Dialog dialog) {
        startActivity(new android.content.Intent(requireContext(), com.vktea.msg.info.ChatSearchActivity.class)
                .putExtra(com.vktea.msg.info.ChatSearchActivity.EXTRA_PEER_ID, dialog.peerId)
                .putExtra(com.vktea.msg.info.ChatSearchActivity.EXTRA_TITLE, dialog.title));
    }

    private void setOffline(boolean offline) {
        if (offlineNotice != null) {
            ((android.widget.TextView) offlineNotice).setText(R.string.dialogs_offline_notice);
            offlineNotice.setVisibility(offline ? View.VISIBLE : View.GONE);
        }
        if (adapter != null) adapter.setOffline(offline);
    }

    private void restoreSnapshot() {
        if (snapshotStore == null || sessionRevoked || sessionUser == null || adapter == null) return;
        final String account = sessionUser;
        final long session = sessionGeneration;
        final DialogsAdapter target = adapter;
        snapshotStore.read(account, session, snapshot -> {
            if (!isAdded() || target != adapter || getView() == null || session != sessionGeneration
                    || session != Session.generation() || !Objects.equals(account, sessionUser)
                    || hasFreshNetwork || snapshot == null || !validSnapshotTime(snapshot.savedAt)) return;
            target.clear();
            for (Dialog dialog : snapshot.dialogs) target.add(dialog);
            safeRows = copySafeRows(snapshot.dialogs);
            hasSafeRows = true;
            safeSavedAt = snapshot.savedAt;
            setOffline(true);
        });
    }

    protected void load() {
        if (adapter == null || refresh == null) return;
        if (Session.generation() != sessionGeneration) { onSessionChanged(); return; }
        if (sessionRevoked) return;
        if (hasSafeRows && !validSnapshotTime(safeSavedAt)) staleRows(adapter);
        final int request = ++generation;
        loading = true;
        final DialogsAdapter target = adapter;
        final String account = sessionUser;
        final long session = sessionGeneration;
        snapshotStore.beginNetworkLoad(account, session);
        refresh.setRefreshing(true);
        requestDialogs(new VKApi.Callback() {
            @Override public void success(JSONObject response) {
                if (!current(request, target)) return;
                JSONObject data = response == null ? null : response.optJSONObject("response");
                if (data != null && data.optJSONArray("items") != null) {
                    String selfId = sessionUser;
        if (selfId != null && !selfId.isEmpty()) {
            DialogsParser.setSelfId(Long.parseLong(selfId));
        }
        List<Dialog> dialogs = DialogsParser.parse(response);
                    hasFreshNetwork = true;
                    safeRows = copySafeRows(dialogs);
                    safeSavedAt = nowMillis();
                    hasSafeRows = true;
                    snapshotStore.write(account, session, safeRows, safeSavedAt);
                    target.clear();
                    for (Dialog dialog : dialogs) target.add(dialog);
                    setOffline(false);
                    applyCachedPeers(target);
                    loadAvatars(request, target);
                } else staleRows(target);
                finishLoad();
            }
            @Override public void error(Exception e) {
                if (current(request, target)) {
                    if (e instanceof VKApi.SessionChangedException) {
                        target.clear(); safeRows.clear(); hasSafeRows = false; safeSavedAt = 0; hasFreshNetwork = false; setOffline(false);
                        snapshotStore.invalidate(account, session);
                    } else staleRows(target);
                    finishLoad();
                }
            }
        });
    }

    private void staleRows(DialogsAdapter target) {
        if (!hasSafeRows || !validSnapshotTime(safeSavedAt)) {
            target.clear(); safeRows.clear(); hasSafeRows = false; safeSavedAt = 0;
            setOffline(true);
            if (offlineNotice != null) ((android.widget.TextView) offlineNotice).setText(R.string.dialogs_offline_unavailable);
            return;
        }
        target.clear();
        for (Dialog item : safeRows) target.add(item);
        setOffline(true);
    }

    protected long nowMillis() { return System.currentTimeMillis(); }
    private boolean validSnapshotTime(long savedAt) {
        long now = nowMillis();
        return savedAt > 0 && now >= savedAt && now - savedAt <= DialogsDiskCache.TTL_MS;
    }

    private static List<Dialog> copySafeRows(List<Dialog> source) {
        java.util.ArrayList<Dialog> safe = new java.util.ArrayList<>();
        for (Dialog row : source) safe.add(new Dialog(row.peerId, row.title, "", "", 0, false, 0));
        return safe;
    }

    private void finishLoad() {
        loading = false;
        refresh.setRefreshing(false);
        if (livePending) {
            livePending = false;
            load();
        }
    }

    /** Transport boundaries also allow isolated UI checks without opening account conversations. */
    protected void requestDialogs(VKApi.Callback callback) {
        VKApi.get(requireContext(), "messages.getDialogs", "count=40&preview_length=64", callback);
    }

    protected void requestUsers(String ids, VKApi.Callback callback) {
        VKApi.get(requireContext(), "users.get", "user_ids=" + ids
                + "&fields=photo_200,photo_100,photo_50", callback);
    }

    protected void requestGroups(String ids, VKApi.Callback callback) {
        VKApi.get(requireContext(), "groups.getById", "group_ids=" + ids, callback);
    }

    private void applyCachedPeers(DialogsAdapter target) {
        long self = DialogsParser.selfId();
        for (Dialog dialog : target.items()) {
            if (dialog.peerId == self) continue; // «Избранное» не трогаем
            String[] cached = PeerCache.load(requireContext(), dialog.peerId);
            if (cached != null) target.applyUser(dialog.peerId, cached[0], cached[1]);
        }
    }

    private void loadAvatars(int request, DialogsAdapter target) {
        Set<String> users = new LinkedHashSet<>();
        Set<String> groups = new LinkedHashSet<>();
        long self = DialogsParser.selfId();
        for (Dialog dialog : target.items()) {
            if (dialog.peerId == self) continue; // «Избранное» — имя не перезаписываем
            if (dialog.peerId > 0 && dialog.peerId < 2_000_000_000L) {
                users.add(String.valueOf(dialog.peerId));
            } else if (dialog.peerId < 0 && dialog.peerId != Long.MIN_VALUE) {
                groups.add(String.valueOf(-dialog.peerId));
            }
        }
        if (!users.isEmpty()) requestUsers(android.text.TextUtils.join(",", users), peersCallback(request, target, false));
        if (!groups.isEmpty()) requestGroups(android.text.TextUtils.join(",", groups), peersCallback(request, target, true));
    }

    private VKApi.Callback peersCallback(int request, DialogsAdapter target, boolean groups) {
        return new VKApi.Callback() {
            @Override public void success(JSONObject response) {
                if (!current(request, target) || response == null) return;
                JSONArray peers = response.optJSONArray("response");
                if (peers == null) {
                    JSONObject data = response.optJSONObject("response");
                    if (data != null) peers = data.optJSONArray(groups ? "groups" : "users");
                }
                if (peers == null) return;
                for (int index = 0; index < peers.length(); index++) {
                    JSONObject peer = peers.optJSONObject(index);
                    if (peer == null) continue;
                    long id = peer.optLong("id", 0);
                    if (id <= 0) continue;
                    String name = groups ? peer.optString("name", "")
                            : (peer.optString("first_name", "") + " " + peer.optString("last_name", "")).trim();
                    String photo = MessageAvatars.photoUrl(peer);
                    PeerCache.store(requireContext(), groups ? -id : id, name, photo);
                    target.applyUser(groups ? -id : id, name, photo);
                    if (!name.trim().isEmpty()) {
                        long peerId = groups ? -id : id;
                        boolean changed = false;
                        for (Dialog row : safeRows) if (row.peerId == peerId && !name.equals(row.title)) {
                            row.title = name; changed = true;
                        }
                        if (changed && hasSafeRows && validSnapshotTime(safeSavedAt)) {
                            snapshotStore.beginNetworkLoad(sessionUser, sessionGeneration);
                            snapshotStore.write(sessionUser, sessionGeneration, safeRows, safeSavedAt);
                        }
                    }
                }
            }
            @Override public void error(Exception e) { }
        };
    }

    private boolean current(int request, DialogsAdapter target) {
        if (!isAdded()) return false;
        if (Session.generation() != sessionGeneration) { onSessionChanged(); return false; }
        return request == generation && target == adapter && getView() != null;
    }

    @Override public void onDestroyView() {
        ++generation;
        loading = false;
        livePending = false;
        adapter = null;
        refresh = null;
        offlineNotice = null;
        hasFreshNetwork = false;
        safeRows.clear();
        hasSafeRows = false;
        safeSavedAt = 0;
        super.onDestroyView();
    }

    @Override public void onDestroy() {
        Session.removeChangeListener(sessionUpdates);
        if (snapshotStore != null) snapshotStore.close();
        super.onDestroy();
    }
}
