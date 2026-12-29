package com.vktea.msg.info;

import android.content.Intent;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.view.View;
import android.view.inputmethod.EditorInfo;
import android.view.inputmethod.InputMethodManager;
import android.widget.EditText;
import android.widget.ProgressBar;
import android.widget.TextView;
import android.widget.Toast;

import androidx.annotation.Nullable;
import androidx.recyclerview.widget.LinearLayoutManager;
import androidx.recyclerview.widget.RecyclerView;

import com.google.android.material.appbar.MaterialToolbar;
import com.vktea.MainActivity;
import com.vktea.R;
import com.vktea.auth.Session;
import com.vktea.msg.ChatActivity;
import com.vktea.msg.ChatAttachment;
import com.vktea.msg.ChatMessage;
import com.vktea.msg.ChatMessagesAdapter;
import com.vktea.msg.info.ChatInfoModels.Page;
import com.vktea.ui.TeaActivity;
import com.vktea.util.Links;
import com.vktea.util.RecyclerSteady;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/** Поиск по сообщениям одной переписки (messages.search с peer_id). */
public class ChatSearchActivity extends TeaActivity {
    public static final String EXTRA_PEER_ID = "peer_id";
    public static final String EXTRA_TITLE = "title";

    private static final long DEBOUNCE_MILLIS = 350;
    /** За сколько строк до конца просится следующая страница. */
    private static final int AHEAD = 5;

    private long peerId, request;
    private int offset;
    private String title = "", query = "";
    private boolean loading, hasMore, failed, loaded;
    /** Поколение сессии, при котором экран читал данные. */
    private long session;
    private ChatInfoError failure;
    private ChatInfoRepository repository;
    private ChatMessagesAdapter adapter;
    private RecyclerView list;
    private ProgressBar progress;
    private TextView state;
    private View retry, clear;
    private EditText input;
    private final List<ChatMessage> results = new ArrayList<>();
    private final Handler handler = new Handler(Looper.getMainLooper());
    private Runnable pending;
    private final Runnable sessionUpdates = this::onSessionChanged;

    /** Граница для офлайн-проверок: репозиторий и переходы подменяются без сети. */
    protected ChatInfoRepository createRepository() { return ChatInfoRepository.create(this); }
    protected void openMessage(ChatMessage message) {
        if (message == null || message.id == 0) return;
        startActivity(new Intent(this, ChatActivity.class)
                .putExtra(ChatActivity.EXTRA_PEER_ID, peerId)
                .putExtra(ChatActivity.EXTRA_TITLE, title)
                .putExtra(ChatActivity.EXTRA_MESSAGE_ID, message.id));
    }
    protected void openProfile(long userId) {
        if (userId == 0) return;
        startActivity(new Intent(this, MainActivity.class).putExtra(MainActivity.EXTRA_OPEN_PROFILE, userId));
    }

    private final ChatMessagesAdapter.Callback messageClicks = new ChatMessagesAdapter.Callback() {
        @Override public void onMessageClicked(ChatMessage message) { openMessage(message); }
        @Override public void onAuthorClicked(long fromId) { openProfile(fromId); }
        @Override public void onAttachmentClicked(ChatAttachment attachment) {
            // В чате вложение открывается штатно: фото, видео и голосовые уже умеет он.
            openMessage(ownerOf(attachment));
        }
        @Override public void onLinkClicked(String url) {
            if (!Links.open(ChatSearchActivity.this, url))
                Toast.makeText(ChatSearchActivity.this, R.string.documents_no_handler, Toast.LENGTH_SHORT).show();
        }
    };

    @Override protected void onCreate(@Nullable Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_chat_search);
        peerId = getIntent().getLongExtra(EXTRA_PEER_ID, 0);
        if (peerId == 0) { finish(); return; }
        title = getIntent().getStringExtra(EXTRA_TITLE);
        if (title == null) title = "";

        MaterialToolbar toolbar = findViewById(R.id.chat_info_toolbar);
        setSupportActionBar(toolbar);
        if (getSupportActionBar() != null) {
            getSupportActionBar().setDisplayShowTitleEnabled(false);
            getSupportActionBar().setDisplayHomeAsUpEnabled(true);
        }
        toolbar.setNavigationOnClickListener(v -> finish());

        input = findViewById(R.id.chat_search_input);
        input.setHint(title.isEmpty() ? getString(R.string.chat_search_title)
                : getString(R.string.chat_search_hint, title));
        input.setOnEditorActionListener((view, actionId, event) -> {
            boolean search = actionId == EditorInfo.IME_ACTION_SEARCH;
            if (search) searchNow();
            return search;
        });
        clear = findViewById(R.id.chat_search_clear);
        clear.setOnClickListener(v -> {
            input.setText("");
            input.requestFocus();
            InputMethodManager keyboard = (InputMethodManager) getSystemService(INPUT_METHOD_SERVICE);
            if (keyboard != null) keyboard.showSoftInput(input, InputMethodManager.SHOW_IMPLICIT);
        });
        input.addTextChangedListener(new android.text.TextWatcher() {
            @Override public void beforeTextChanged(CharSequence s, int start, int count, int after) { }
            @Override public void onTextChanged(CharSequence s, int start, int before, int count) { }
            @Override public void afterTextChanged(android.text.Editable s) {
                query = s.toString().trim();
                if (clear != null) clear.setVisibility(query.isEmpty() ? View.INVISIBLE : View.VISIBLE);
                schedule();
            }
        });

        list = findViewById(R.id.chat_search_list);
        list.setLayoutManager(new LinearLayoutManager(this));
        adapter = new ChatMessagesAdapter(messageClicks, peerId);
        // В Coffee в чате тап по сообщению ничего не делает, здесь он открывает найденное.
        adapter.setOpenOnClick(true);
        list.setAdapter(adapter);
        RecyclerSteady.steady(list);
        list.addOnScrollListener(new RecyclerView.OnScrollListener() {
            @Override public void onScrolled(RecyclerView recyclerView, int dx, int dy) { maybePage(); }
        });
        progress = findViewById(R.id.chat_search_progress);
        state = findViewById(R.id.chat_search_state);
        retry = findViewById(R.id.chat_search_retry);
        retry.setOnClickListener(v -> searchNow());
        repository = createRepository();
        session = Session.generation();
        Session.addChangeListener(sessionUpdates);
        if (savedInstanceState == null) {
            input.requestFocus();
            InputMethodManager keyboard = (InputMethodManager) getSystemService(INPUT_METHOD_SERVICE);
            if (keyboard != null) keyboard.showSoftInput(input, InputMethodManager.SHOW_IMPLICIT);
        }
        render();
    }

    @Override protected void onDestroy() {
        handler.removeCallbacks(pending);
        Session.removeChangeListener(sessionUpdates);
        if (repository != null) repository.close();
        super.onDestroy();
    }

    // ---- поиск ----------------------------------------------------------------------------------

    private void schedule() {
        handler.removeCallbacks(pending);
        final String text = query;
        pending = () -> search(text);
        handler.postDelayed(pending, DEBOUNCE_MILLIS);
    }

    /** Поиск без паузы: клавиша поиска на клавиатуре, повтор, смена аккаунта. */
    private void searchNow() {
        handler.removeCallbacks(pending);
        search(query);
    }

    private void search(String text) {
        request++;
        results.clear();
        adapter.replaceAll(Collections.emptyList());
        offset = 0;
        hasMore = false;
        loading = false;
        failed = false;
        loaded = false;
        query = text;
        if (query.isEmpty()) render();
        else page();
    }

    private void maybePage() {
        if (!hasMore || loading || failed || list.getLayoutManager() == null) return;
        int last = ((LinearLayoutManager) list.getLayoutManager()).findLastVisibleItemPosition();
        if (last >= adapter.getItemCount() - AHEAD) page();
    }

    private void page() {
        if (repository == null) return;
        loading = true;
        failed = false;
        final long current = request;
        final int at = offset;
        render();
        repository.search(peerId, query, at, new ChatInfoRepository.Callback<Page<ChatMessage>>() {
            @Override public void success(Page<ChatMessage> page) {
                if (current != request || isFinishing() || isDestroyed()) return;
                loading = false;
                loaded = true;
                hasMore = page.hasMore && !page.items.isEmpty();
                offset = at + page.items.size();
                results.addAll(page.items);
                adapter.replaceAll(results);
                render();
                // Короткая страница не вызывает прокрутки, поэтому следующую просим сами.
                list.post(() -> { if (!isFinishing() && !isDestroyed()) maybePage(); });
            }
            @Override public void error(ChatInfoError error) {
                if (current != request || isFinishing() || isDestroyed()) return;
                loading = false;
                failed = true;
                failure = error;
                render();
            }
        });
    }

    private void onSessionChanged() {
        // Уведомление, отправленное до подписки, относится к прежнему состоянию и игнорируется.
        if (Session.generation() == session) return;
        if (!Session.isAuthorized(this)) { finish(); return; }
        if (!query.isEmpty()) search(query);
    }

    private void render() {
        if (progress == null) return;
        boolean empty = results.isEmpty();
        progress.setVisibility(loading && empty ? View.VISIBLE : View.GONE);
        boolean explain = !loading && empty;
        state.setVisibility(explain ? View.VISIBLE : View.GONE);
        retry.setVisibility(explain && failed ? View.VISIBLE : View.GONE);
        if (!explain) return;
        if (failed) state.setText(ChatInfoTexts.error(this, R.string.chat_search_error_code,
                R.string.chat_search_error, failure));
        else if (query.isEmpty()) state.setText(R.string.chat_search_prompt);
        else state.setText(R.string.chat_search_nothing);
    }

    private ChatMessage ownerOf(ChatAttachment attachment) {
        if (attachment == null) return null;
        for (ChatMessage message : results) {
            if (message.attachments == null) continue;
            for (ChatAttachment item : message.attachments) if (item == attachment) return message;
        }
        return null;
    }
}
