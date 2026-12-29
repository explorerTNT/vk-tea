package com.vktea.msg;

import android.content.Intent;
import android.content.SharedPreferences;
import android.graphics.Rect;
import android.graphics.Color;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.text.Editable;
import android.text.SpannableString;
import android.text.Spanned;
import android.text.TextWatcher;
import android.text.format.DateUtils;
import android.text.style.ImageSpan;
import android.view.MenuItem;
import android.view.View;
import android.view.ViewTreeObserver;
import android.widget.EditText;
import android.widget.ImageView;
import android.widget.TextView;
import android.widget.Toast;

import androidx.appcompat.app.AppCompatActivity;
import androidx.appcompat.app.AlertDialog;
import androidx.appcompat.widget.Toolbar;
import androidx.core.graphics.Insets;
import androidx.core.view.ViewCompat;
import androidx.core.view.WindowCompat;
import androidx.core.view.WindowInsetsCompat;
import androidx.recyclerview.widget.LinearLayoutManager;
import androidx.recyclerview.widget.RecyclerView;

import com.vktea.R;
import com.vktea.api.VKApi;
import com.vktea.auth.Session;
import com.vktea.feed.PostPhotosRenderer;
import com.vktea.feed.ViewerPhoto;
import com.vktea.feed.VideoPlayerActivity;

import org.json.JSONArray;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.Objects;

public class ChatActivity extends com.vktea.ui.TeaActivity implements StickerPanelFragment.Listener {
    public static final String EXTRA_PEER_ID = "peer_id";
    public static final String EXTRA_TITLE = "title";
    public static final String EXTRA_PHOTO = "photo";
    /** Сообщение, к которому чат прокручивается после загрузки (переход из поиска по чату). */
    public static final String EXTRA_MESSAGE_ID = "message_id";
    /** Текст, который лежит в поле ввода при открытии (ответ на историю со ссылкой на неё). */
    public static final String EXTRA_DRAFT = "draft";

    private long peerId;
    private long anchorMessageId;
    private boolean isSelfChat;
    private ChatMessagesAdapter adapter;
    private RecyclerView list;
    private View loadingView;
    private View stateView;
    private TextView stateText;
    private View retry;
    private ImageView peerAvatar;
    /** Меню «···» шапки: держим, чтобы закрыть его вместе с экраном. */
    private androidx.appcompat.widget.PopupMenu privacyMenu;
    private TextView peerName;
    private TextView peerStatus;
    private MessageForwarder forwarder;
    private final Set<MessageForwarder> textSends = new HashSet<>();
    private boolean forwardBusy;
    private android.widget.LinearLayout contextBar;
    private android.widget.ImageView contextIcon;
    private android.widget.TextView contextText;
    private EditText inputView;
    private long replyMessageId;
    private long editingMessageId;
    /** Редактируемое сообщение целиком: его вложения нужно переслать в messages.edit. */
    private ChatMessage editingMessage;
    @androidx.annotation.Nullable private String draftBeforeEditing;
    private boolean editInFlight;
    private long composerRevision;
    private final List<Long> barForwardIds = new ArrayList<>();
    private final List<ChatMessage> barForwardMessages = new ArrayList<>();
    private final Set<Long> selectedIds = new HashSet<>();
    private androidx.appcompat.view.ActionMode selectionMode;
    private VoiceMessagePlayer voicePlayer;
    private ChatAudioPlayer chatAudioPlayer;
    private VoiceMessageRecorder voiceRecorder;
    private ChatFileSender fileSender;
    private boolean loading;
    private boolean livePending;
    private boolean liveStarted;
    private boolean startedOnce;
    private long sessionGeneration;
    @androidx.annotation.Nullable private String sessionUser;
    private long historyGeneration;
    private boolean sessionEnded;
    private boolean foregroundResumed;
    private volatile boolean visibleReadEligible;
    private long inReadCursor = -1;
    private boolean readInFlight;
    private long lastReadAttemptAt;
    private final Handler readHandler = new Handler(Looper.getMainLooper());
    private final Runnable delayedVisibleRead = this::scheduleVisibleReadAfterDebounce;
    private final Set<Long> attemptedReadIds = new LinkedHashSet<>();
    @androidx.annotation.Nullable private ViewTreeObserver.OnPreDrawListener pendingRead;
    private final SharedPreferences.OnSharedPreferenceChangeListener privacyUpdates = (prefs, key) -> updateReadEligibility();
    private final Runnable sessionUpdates = () -> { synchronizeSession(); updateReadEligibility(); };
    private final TypingState typing = new TypingState(SystemClock::elapsedRealtime);
    private final Map<Integer, String[]> typingNames = new HashMap<>();
    private final Set<Integer> typingNameRequests = new HashSet<>();
    private CharSequence baseStatusText;
    private int baseStatusVisibility = View.GONE;
    private boolean typingExpiryPosted;
    private boolean composerSilent;
    private boolean inlineStickersVisible, waitingForImeToHide;
    private androidx.activity.OnBackPressedCallback stickerBack;
    private final Runnable typingExpiry = this::expireTyping;
    private final MessageLongPoll.Listener liveUpdates = new MessageLongPoll.Listener() {
        @Override public void onMessagesChanged() { onLiveMessagesChanged(); }
        @Override public void onPeerActivity(long eventPeer, int userId, boolean active) {
            onLivePeerActivity(eventPeer, userId, active);
        }
    };

    private long ownUserId() {
        try {
            return sessionUser == null ? 0 : Long.parseLong(sessionUser);
        } catch (NumberFormatException ignored) {
            return 0;
        }
    }

    /** LongPoll typing and message signals of the open dialog. Own signals are never shown. */
    protected void onLivePeerActivity(long eventPeer, int userId, boolean active) {
        if (eventPeer != peerId || isSelfChat || userId <= 0 || userId >= 2_000_000_000
                || userId == ownUserId()) return;
        if (active ? typing.touch(userId) : typing.stop(userId)) renderPeerStatus();
        if (!active) return;
        scheduleTypingExpiry();
        if (peerId >= 2_000_000_000L && !typingNames.containsKey(userId)) resolveTypingNames();
    }

    private void scheduleTypingExpiry() {
        if (typingExpiryPosted || !typing.isTyping()) return;
        typingExpiryPosted = true;
        readHandler.postDelayed(typingExpiry, typing.nextExpiry());
    }

    private void expireTyping() {
        typingExpiryPosted = false;
        if (typing.expire()) renderPeerStatus();
        scheduleTypingExpiry();
    }

    private void clearTyping() {
        readHandler.removeCallbacks(typingExpiry);
        typingExpiryPosted = false;
        typing.clear();
        renderPeerStatus();
    }

    /** Typing replaces the subtitle; the stored online status returns when nobody is typing. */
    private void renderPeerStatus() {
        if (peerStatus == null || isSelfChat) return;
        CharSequence text = typingText();
        if (text == null) {
            peerStatus.setText(baseStatusText);
            peerStatus.setVisibility(baseStatusVisibility);
            return;
        }
        peerStatus.setText(text);
        peerStatus.setVisibility(View.VISIBLE);
    }

    private String typingName(int userId) {
        String[] known = typingNames.get(userId);
        return known == null ? "?" : TypingState.name(known[0], known[1]);
    }

    private CharSequence typingText() {
        List<Integer> users = typing.users();
        if (users.isEmpty()) return null;
        String text;
        if (peerId < 2_000_000_000L) {
            text = getString(R.string.typing_empty);
        } else {
            List<String> names = new ArrayList<>();
            for (int userId : users) names.add(typingName(userId));
            if (names.size() == 1) text = getString(R.string.typing_one, names.get(0));
            else if (names.size() == 2) text = getString(R.string.typing_two, names.get(0), names.get(1));
            else text = getResources().getQuantityString(R.plurals.typing_more, names.size() - 1,
                    names.get(0), names.size() - 1);
        }
        SpannableString span = new SpannableString(text + " ...");
        span.setSpan(new ImageSpan(new TypingDrawable(getResources().getDisplayMetrics().density,
                        peerStatus.getCurrentTextColor())),
                text.length() + 1, text.length() + 4, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
        return span;
    }

    private void rememberNames(JSONArray profiles) {
        if (profiles == null) return;
        for (int i = 0; i < profiles.length(); i++) {
            JSONObject profile = profiles.optJSONObject(i);
            long id = profile == null ? 0 : profile.optLong("id");
            if (id <= 0 || id >= 2_000_000_000L) continue;
            String first = profile.optString("first_name");
            String last = profile.optString("last_name");
            if (first.isEmpty() && last.isEmpty()) continue;
            typingNames.put((int) id, new String[] {first, last});
        }
    }

    /** Chat authors missing from the loaded history are resolved on demand. */
    private void resolveTypingNames() {
        StringBuilder ids = new StringBuilder();
        List<Integer> requested = new ArrayList<>();
        for (int userId : typing.users()) {
            if (typingNames.containsKey(userId) || typingNameRequests.contains(userId)) continue;
            if (ids.length() > 0) ids.append(',');
            ids.append(userId);
            typingNameRequests.add(userId);
            requested.add(userId);
        }
        if (requested.isEmpty() || sessionUser == null) return;
        final String requestUser = sessionUser;
        final long requestSession = sessionGeneration;
        VKApi.get(this, "users.get", "user_ids=" + ids + "&fields=first_name,last_name", new VKApi.Callback() {
            @Override public void success(JSONObject json) {
                runOnUiThread(() -> {
                    typingNameRequests.removeAll(requested);
                    if (isFinishing() || isDestroyed() || requestSession != sessionGeneration
                            || !Objects.equals(requestUser, Session.getUserId(ChatActivity.this))) return;
                    rememberNames(json == null ? null : json.optJSONArray("response"));
                    renderPeerStatus();
                });
            }
            @Override public void error(Exception e) {
                runOnUiThread(() -> typingNameRequests.removeAll(requested));
            }
        });
    }

    /** Coffee: one messages.setActivity per 5 seconds while the composer text changes. */
    private void sendTypingIfNeeded() {
        if (peerId == 0 || isSelfChat || !foregroundResumed || composerSilent || editingMessageId != 0
                || sessionUser == null || inputView == null || inputView.getText().length() == 0) return;
        final String requestUser = sessionUser;
        final long requestPeer = peerId;
        final long requestSession = sessionGeneration;
        synchronized (Session.class) {
            if (!typing.readyToSend() || requestSession != Session.generation()
                    || ChatPrivacyPreferences.hideTyping(this, requestUser, requestPeer)) return;
        }
        final android.content.Context app = getApplicationContext();
        VKApi.mutateGuarded(app, "messages.setActivity", "peer_id=" + requestPeer + "&type=typing",
                new VKApi.Callback() {
                    @Override public void success(JSONObject response) { }
                    @Override public void error(Exception e) { }
                }, () -> {
                    synchronized (Session.class) {
                        return requestSession == Session.generation() && Session.isAuthorized(app)
                                && Objects.equals(requestUser, Session.getUserId(app))
                                && !ChatPrivacyPreferences.hideTyping(app, requestUser, requestPeer);
                    }
                });
    }

    protected void onLiveMessagesChanged() {
        if (loading) livePending = true;
        else {
            loadHistory(true);
            // Курсор out_read и закреп меняются при событиях LongPoll (прочтение, закреп).
            loadPinnedMessage();
        }
    }
    private long localId = -100;
    private final List<ChatMessage> historyMessages = new ArrayList<>();
    private final List<ChatMessage> rewoundMessages = new ArrayList<>();
    private final List<LocalMessage> localMessages = new ArrayList<>();

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        WindowCompat.setDecorFitsSystemWindows(getWindow(), false);
        setContentView(R.layout.activity_chat);
        if (com.vktea.ui.AppearanceSettings.isStyleB(this)) applyStyleB();
        View root = findViewById(R.id.chat_root);
        ViewCompat.setOnApplyWindowInsetsListener(root, (view, windowInsets) -> {
            Insets bars = windowInsets.getInsets(WindowInsetsCompat.Type.systemBars()
                    | WindowInsetsCompat.Type.displayCutout());
            Insets keyboard = windowInsets.getInsets(WindowInsetsCompat.Type.ime());
            if (inlineStickersVisible) {
                boolean imeVisible = windowInsets.isVisible(WindowInsetsCompat.Type.ime());
                if (!imeVisible) waitingForImeToHide = false;
                else if (!waitingForImeToHide) setInlineStickersVisible(false);
            }
            view.setPadding(bars.left, bars.top, bars.right, Math.max(bars.bottom, keyboard.bottom));
            return WindowInsetsCompat.CONSUMED;
        });
        WindowCompat.getInsetsController(getWindow(), root).setAppearanceLightStatusBars(false);
        WindowCompat.getInsetsController(getWindow(), root).setAppearanceLightNavigationBars(false);
        getWindow().setStatusBarColor(Color.TRANSPARENT);
        getWindow().setNavigationBarColor(Color.TRANSPARENT);

        peerId = getIntent().getLongExtra(EXTRA_PEER_ID, 0);
        if (savedInstanceState == null) anchorMessageId = getIntent().getLongExtra(EXTRA_MESSAGE_ID, 0);
        Session.Snapshot initialSession = Session.snapshot(this);
        sessionGeneration = initialSession.generation;
        sessionUser = initialSession.userId;
        Session.addChangeListener(sessionUpdates);
        isSelfChat = DialogsParser.isSelfChat(this, peerId);
        Toolbar toolbar = findViewById(R.id.chat_toolbar);
        setSupportActionBar(toolbar);
        if (getSupportActionBar() != null) {
            getSupportActionBar().setDisplayShowTitleEnabled(false);
            getSupportActionBar().setDisplayHomeAsUpEnabled(true);
        }
        toolbar.setNavigationOnClickListener(v -> finish());
        View privacy = findViewById(R.id.chat_privacy);
        privacy.setEnabled(peerId != 0);
        privacy.setOnClickListener(v -> {
            if (!synchronizeSession()) return;
            androidx.appcompat.widget.PopupMenu menu = privacyMenu = new androidx.appcompat.widget.PopupMenu(this, v);
            menu.getMenu().add(R.string.chat_privacy_title).setOnMenuItemClickListener(item -> {
                if (synchronizeSession()) ChatPrivacyDialog.show(this, sessionUser, sessionGeneration, peerId);
                return true;
            });
            // Coffee: per-dialog «Скрытый набор» checkbox.
            if (ChatPrivacyPreferences.canSetTyping(sessionUser, peerId)) {
                MenuItem hidden = menu.getMenu().add(R.string.typing_hidden_title).setCheckable(true);
                hidden.setChecked(ChatPrivacyPreferences.hideTyping(this, sessionUser, peerId));
                hidden.setOnMenuItemClickListener(item -> {
                    if (!synchronizeSession()) return true;
                    boolean enable = !ChatPrivacyPreferences.hideTyping(this, sessionUser, peerId);
                    ChatPrivacyPreferences.setTypingHidden(this, sessionUser, peerId, enable);
                    Toast.makeText(this, enable ? R.string.typing_hidden_on : R.string.typing_hidden_off,
                            Toast.LENGTH_SHORT).show();
                    return true;
                });
            }
            // Coffee: в меню диалога есть «Вложения»; в классике для личной переписки это единственный вход.
            if (!com.vktea.ui.AppearanceSettings.isStyleB(this)) {
                menu.getMenu().add(0, R.id.chat_menu_attachments, 0, R.string.chat_info_attachments)
                        .setOnMenuItemClickListener(item -> {
                    if (synchronizeSession()) openAttachments();
                    return true;
                });
            }
            menu.show();
        });
        peerAvatar = findViewById(R.id.chat_peer_avatar);
        if (com.vktea.ui.ClassicRows.classic(this)) com.vktea.ui.ClassicRows.toolbarLogo(peerAvatar);
        peerName = findViewById(R.id.chat_peer_name);
        peerStatus = findViewById(R.id.chat_peer_status);
        // Coffee: тап по шапке открывает страницу собеседника (не для бесед). Беседа открывает
        // её сведения, в современной теме сведения есть и у личной переписки.
        View header = peerName.getParent() instanceof View ? (View) peerName.getParent() : null;
        if (header != null) header.setOnClickListener(v -> openPeerInfo());
        View headerSearch = findViewById(R.id.chat_search);
        if (headerSearch != null)
            headerSearch.setOnClickListener(v -> { if (synchronizeSession()) openChatSearch(); });
        String title = getIntent().getStringExtra(EXTRA_TITLE);
        if (isSelfChat) {
            peerName.setText(R.string.favorites);
            peerStatus.setVisibility(View.GONE);
            peerAvatar.setImageResource(R.drawable.ic_favorites);
            peerAvatar.setScaleType(android.widget.ImageView.ScaleType.FIT_CENTER);
            int pad = (int) android.util.TypedValue.applyDimension(
                    android.util.TypedValue.COMPLEX_UNIT_DIP, 6, getResources().getDisplayMetrics());
            peerAvatar.setPadding(pad, pad, pad, pad);
        } else {
            peerName.setText(title == null || title.isEmpty() ? getString(R.string.section_messages) : title);
            bindPeerPhoto(getIntent().getStringExtra(EXTRA_PHOTO));
        }

        list = findViewById(R.id.chat_list);
        LinearLayoutManager layout = new LinearLayoutManager(this);
        layout.setStackFromEnd(true);
        list.setLayoutManager(layout);
        list.addOnScrollListener(new RecyclerView.OnScrollListener() {
            @Override public void onScrolled(@androidx.annotation.NonNull RecyclerView recyclerView, int dx, int dy) {
                scheduleVisibleRead();
            }
        });
        getSharedPreferences("settings", MODE_PRIVATE).registerOnSharedPreferenceChangeListener(privacyUpdates);
        getSharedPreferences("chat_read_receipt_overrides", MODE_PRIVATE).registerOnSharedPreferenceChangeListener(privacyUpdates);
        voicePlayer = createVoicePlayer();
        voicePlayer.setObserver((attachment, playing, position, duration) -> {
            if (adapter != null) adapter.setVoicePlayback(attachment, playing, position, duration);
        });
        adapter = new ChatMessagesAdapter(chatCallback(), peerId);
        list.setAdapter(adapter);
        com.vktea.util.RecyclerSteady.steady(list);
        loadingView = findViewById(R.id.chat_loading);
        stateView = findViewById(R.id.chat_state);
        stateText = findViewById(R.id.chat_state_text);
        retry = findViewById(R.id.chat_retry);
        retry.setOnClickListener(v -> loadHistory());

        View send = findViewById(R.id.chat_send);
        EditText input = findViewById(R.id.chat_input);
        inputView = input;
        if (com.vktea.ui.AppearanceSettings.isStyleB(this)) {
            stickerBack = new androidx.activity.OnBackPressedCallback(false) {
                @Override public void handleOnBackPressed() { setInlineStickersVisible(false); }
            };
            getOnBackPressedDispatcher().addCallback(this, stickerBack);
            input.setOnClickListener(v -> { if (inlineStickersVisible) setInlineStickersVisible(false); });
        }
        contextBar = findViewById(R.id.chat_context_bar);
        contextIcon = findViewById(R.id.chat_context_icon);
        contextText = findViewById(R.id.chat_context_text);
        findViewById(R.id.chat_context_cancel).setOnClickListener(v -> cancelComposerContext());
        voiceRecorder = createVoiceRecorder(peerId, this::onLiveMessagesChanged);
        fileSender = createFileSender(peerId, this::onLiveMessagesChanged);
        if (savedInstanceState != null && savedInstanceState.getBoolean("pin_file_picker_pending"))
            fileSender.pickerRestoredWithoutResult();
        View attach = findViewById(R.id.chat_attach);
        attach.setEnabled(peerId != 0);
        attach.setOnClickListener(v -> {
            if (synchronizeSession()) { setInlineStickersVisible(false); fileSender.choose(); }
        });
        View voice = findViewById(R.id.chat_voice);
        voice.setEnabled(peerId != 0);
        voice.setOnClickListener(v -> {
            if (synchronizeSession()) { setInlineStickersVisible(false); voiceRecorder.start(); }
        });
        View stickers = findViewById(R.id.chat_stickers);
        stickers.setOnClickListener(v -> {
            if (synchronizeSession() && !composerHasContext() && !editInFlight)
                openStickerPanel();
        });
        input.addTextChangedListener(new TextWatcher() {
            @Override public void beforeTextChanged(CharSequence s, int start, int count, int after) { }
            @Override public void onTextChanged(CharSequence s, int start, int before, int count) {
                composerRevision++;
                updateComposerSend();
                sendTypingIfNeeded();
            }
            @Override public void afterTextChanged(Editable s) { }
        });
        // Ссылка на историю уже в поле, остаётся дописать слова.
        if (savedInstanceState == null) {
            String draft = getIntent().getStringExtra(EXTRA_DRAFT);
            if (draft != null && !draft.isEmpty()) {
                input.setText(draft);
                input.setSelection(draft.length());
            }
        }
        updateComposerSend();
        send.setOnClickListener(v -> {
            if (!synchronizeSession()) return;
            String text = input.getText().toString().trim();
            if (peerId == 0 || editInFlight || (text.isEmpty() && barForwardIds.isEmpty())) return;
            if (editingMessageId == 0) input.setText("");
            sendMessage(text);
        });

        if (peerId == 0) {
            showState(R.string.chat_unavailable, false);
            input.setEnabled(false);
        } else {
            loadHistory();
            loadPinnedMessage();
        }
        if (savedInstanceState != null && savedInstanceState.getBoolean("inline_stickers_visible")
                && com.vktea.ui.AppearanceSettings.isStyleB(this) && peerId != 0 && !sessionEnded) {
            showInlineStickerPanel(0, 0);
        }
        ViewCompat.requestApplyInsets(root);
    }

    /** The same views and handlers remain in use in both appearances. */
    private void applyStyleB() {
        int page = com.vktea.ui.TeaColors.get(this, R.color.chat_background);
        int text = com.vktea.ui.TeaColors.get(this, R.color.chat_bubble_text);
        android.content.res.ColorStateList light = android.content.res.ColorStateList.valueOf(text);
        android.widget.LinearLayout composer = findViewById(R.id.chat_composer);
        composer.setBackgroundColor(page);
        int pad = Math.round(4 * getResources().getDisplayMetrics().density);
        composer.setPadding(pad, pad, pad, pad);
        // Keep every real action available, with the input adjacent to the sticker picker.
        View sticker = findViewById(R.id.chat_stickers);
        View voice = findViewById(R.id.chat_voice);
        composer.removeView(sticker);
        composer.removeView(voice);
        EditText input = findViewById(R.id.chat_input);
        int inputIndex = composer.indexOfChild(input);
        composer.addView(sticker, inputIndex + 1);
        composer.addView(voice, inputIndex + 2);
        input.setBackgroundResource(R.drawable.style_b_chat_input);
        input.setTextColor(text);
        input.setHintTextColor(0xFFBFB6C8);
        int horizontal = Math.round(12 * getResources().getDisplayMetrics().density);
        int vertical = Math.round(10 * getResources().getDisplayMetrics().density);
        input.setPadding(horizontal, vertical, horizontal, vertical);
        int[] icons = {R.id.chat_attach, R.id.chat_stickers, R.id.chat_voice, R.id.chat_send};
        for (int id : icons) androidx.core.widget.ImageViewCompat.setImageTintList(findViewById(id), light);
        findViewById(R.id.chat_send).setBackgroundResource(R.drawable.style_b_chat_send);
        // Поиск по чату в современной теме живёт в шапке рядом с меню.
        findViewById(R.id.chat_search).setVisibility(View.VISIBLE);
        ((TextView) findViewById(R.id.chat_peer_status)).setTextColor(0xFFD4C8DC);
        ((TextView) findViewById(R.id.chat_state_text)).setTextColor(0xFFD4C8DC);
        ((TextView) findViewById(R.id.chat_pinned_text)).setTextColor(text);
        ((TextView) findViewById(R.id.chat_context_text)).setTextColor(text);
    }

    // Factories let the isolated QA build use synthetic transports without altering user sessions.
    protected VoiceMessagePlayer createVoicePlayer() { return new VoiceMessagePlayer(this); }
    protected void prefetchStickers() { VkStickerRepository.preload(getApplicationContext()); }
    protected void openStickerPanel() {
        if (!com.vktea.ui.AppearanceSettings.isStyleB(this)) {
            StickerPanelFragment.show(getSupportFragmentManager(), peerId);
        } else if (inlineStickersVisible) {
            setInlineStickersVisible(false);
            inputView.requestFocus();
            WindowCompat.getInsetsController(getWindow(), inputView).show(WindowInsetsCompat.Type.ime());
        } else showInlineStickerPanel(0, 0);
    }
    protected void openStickerPack(long packId, long stickerId) {
        if (com.vktea.ui.AppearanceSettings.isStyleB(this)) showInlineStickerPanel(packId, stickerId);
        else StickerPanelFragment.show(getSupportFragmentManager(), peerId, packId, stickerId);
    }

    protected StickerPanelFragment createInlineStickerPanel(long packId, long stickerId) {
        return StickerPanelFragment.create(peerId, packId, stickerId);
    }

    private void showInlineStickerPanel(long packId, long stickerId) {
        androidx.fragment.app.FragmentManager manager = getSupportFragmentManager();
        if (manager.isStateSaved() || peerId == 0 || sessionEnded) return;
        androidx.fragment.app.Fragment found = manager.findFragmentByTag(StickerPanelFragment.TAG);
        StickerPanelFragment panel;
        if (found instanceof StickerPanelFragment && !((StickerPanelFragment) found).getShowsDialog()) {
            panel = (StickerPanelFragment) found;
            if (packId > 0 || stickerId > 0) panel.focusTarget(packId, stickerId);
        } else {
            if (found != null) manager.beginTransaction().remove(found).commitNow();
            panel = createInlineStickerPanel(packId, stickerId);
            manager.beginTransaction().add(R.id.chat_sticker_panel, panel, StickerPanelFragment.TAG).commitNow();
        }
        waitingForImeToHide = true;
        WindowCompat.getInsetsController(getWindow(), findViewById(R.id.chat_root)).hide(WindowInsetsCompat.Type.ime());
        setInlineStickersVisible(true);
    }

    private void setInlineStickersVisible(boolean visible) {
        View panel = findViewById(R.id.chat_sticker_panel);
        if (panel == null || !com.vktea.ui.AppearanceSettings.isStyleB(this)) return;
        inlineStickersVisible = visible;
        if (!visible) waitingForImeToHide = false;
        android.widget.LinearLayout.LayoutParams params = (android.widget.LinearLayout.LayoutParams) panel.getLayoutParams();
        params.height = visible ? Math.min(Math.round(300 * getResources().getDisplayMetrics().density),
                Math.round(getResources().getDisplayMetrics().heightPixels * .38f)) : 0;
        panel.setLayoutParams(params);
        panel.setVisibility(visible ? View.VISIBLE : View.GONE);
        ImageView toggle = findViewById(R.id.chat_stickers);
        toggle.setImageResource(visible ? R.drawable.style_b_keyboard : R.drawable.ic_chat_sticker);
        toggle.setContentDescription(getString(visible ? R.string.stickers_show_keyboard : R.string.chat_sticker_button));
        if (stickerBack != null) stickerBack.setEnabled(visible);
    }

    private ChatMessagesAdapter.Callback chatCallback() {
        return new ChatMessagesAdapter.Callback() {
            @Override public void onAttachmentClicked(ChatAttachment attachment) { openAttachment(attachment); }
            @Override public void onWallPhotoClicked(List<ChatAttachment> photos, int index) {
                if (!synchronizeSession() || index < 0 || index >= photos.size()) return;
                ArrayList<String> urls = new ArrayList<>();
                ArrayList<ViewerPhoto> details = new ArrayList<>();
                for (ChatAttachment photo : photos) {
                    ViewerPhoto metadata = photo.viewerPhoto;
                    urls.add(metadata != null && !metadata.url.isEmpty() ? metadata.url : photo.previewUrl);
                    details.add(metadata);
                }
                PostPhotosRenderer.openViewer(ChatActivity.this, urls, details, index);
            }
            @Override public void onVoiceSeek(ChatAttachment attachment, float fraction) {
                voicePlayer.seek(attachment, fraction);
            }
            @Override public void onMessageLongClicked(ChatMessage message) { showMessageActions(message); }
            @Override public void onMessageClicked(ChatMessage message) {
                // Coffee: в классике тап по сообщению открывает меню действий, а выбор нескольких
                // сообщений включается из этого же меню.
                if (selectionMode == null && !com.vktea.ui.AppearanceSettings.isStyleB(ChatActivity.this)) {
                    openMessageMenu(message);
                    return;
                }
                toggleSelection(message);
            }
            @Override public void onAuthorClicked(long fromId) { openAuthorProfile(fromId); }
            @Override public void onQuoteClicked(long messageId) { scrollToMessage(messageId); }
            @Override public void onAttachmentLongClicked(ChatAttachment attachment) {
                showAttachmentActions(attachment);
            }
            @Override public void onLinkClicked(String url) {
                if (!com.vktea.util.Links.open(ChatActivity.this, url)) {
                    Toast.makeText(ChatActivity.this, R.string.chat_attachment_open_failed,
                            Toast.LENGTH_SHORT).show();
                }
            }
        };
    }    protected VoiceMessageRecorder createVoiceRecorder(long peer, Runnable sent) { return new VoiceMessageRecorder(this, peer, sent); }
    protected ChatFileSender createFileSender(long peer, Runnable sent) { return new ChatFileSender(this, peer, sent); }
    MessageForwarder createMessageForwarder() { return new MessageForwarder(this); }

    /** Separate transport boundary lets offline UI tests use synthetic history only. */
    protected void requestHistory(VKApi.Callback callback) {
        // 5.92: reply_message возвращается полноценным объектом с id оригинала
        // (на 5.82 ответ вырождается в урезанный fwd без id - живая проверка 18.11.2026).
        VKApi.get(this, "messages.getHistory", "peer_id=" + peerId
                + "&count=50&rev=0&extended=1&photo_sizes=1"
                + "&fields=first_name,last_name,photo_200,photo_100,photo_50,online,last_seen",
                callback, "5.92");
    }

    /** Read receipts are limited to incoming message rows that have actually reached a visible layout. */
    private void updateReadEligibility() {
        visibleReadEligible = foregroundResumed && liveStarted && hasWindowFocus() && !sessionEnded
                && !com.vktea.pin.PinGuard.isLocked(this)
                && peerId != 0 && sessionGeneration == Session.generation() && Session.isAuthorized(this)
                && !ChatPrivacyPreferences.hideReadReceipts(this, sessionUser, peerId);
        if (visibleReadEligible) scheduleVisibleRead();
        else {
            readHandler.removeCallbacks(delayedVisibleRead);
            clearPendingVisibleRead();
        }
    }

    private void scheduleVisibleRead() {
        if (!visibleReadEligible || inReadCursor < 0 || readInFlight || list == null) return;
        readHandler.removeCallbacks(delayedVisibleRead);
        long elapsed = SystemClock.elapsedRealtime() - lastReadAttemptAt;
        long delay = lastReadAttemptAt == 0 ? 600 : Math.max(600, 2000 - Math.max(0, elapsed));
        readHandler.postDelayed(delayedVisibleRead, delay);
    }

    private void scheduleVisibleReadAfterDebounce() {
        if (!visibleReadEligible || inReadCursor < 0 || readInFlight || list == null || pendingRead != null) return;
        ViewTreeObserver observer = list.getViewTreeObserver();
        if (!observer.isAlive()) return;
        pendingRead = () -> {
            clearPendingVisibleRead();
            markVisibleIncoming();
            return true;
        };
        observer.addOnPreDrawListener(pendingRead);
        list.invalidate();
    }

    private void clearPendingVisibleRead() {
        if (pendingRead == null) return;
        if (list != null && list.getViewTreeObserver().isAlive())
            list.getViewTreeObserver().removeOnPreDrawListener(pendingRead);
        pendingRead = null;
    }

    private void markVisibleIncoming() {
        if (!visibleReadEligible || com.vktea.pin.PinGuard.isLocked(this) || inReadCursor < 0 || readInFlight || list == null || adapter == null || !list.isShown()
                || !(list.getLayoutManager() instanceof LinearLayoutManager)) return;
        if (list.isComputingLayout() || list.hasPendingAdapterUpdates()) {
            scheduleVisibleRead();
            return;
        }
        LinearLayoutManager layout = (LinearLayoutManager) list.getLayoutManager();
        int first = layout.findFirstVisibleItemPosition(), last = layout.findLastVisibleItemPosition();
        if (first == RecyclerView.NO_POSITION || last == RecyclerView.NO_POSITION) return;
        Rect visibleList = new Rect();
        if (!list.getGlobalVisibleRect(visibleList)) return;
        List<ChatMessage> rows = adapter.currentMessages();
        List<Long> ids = new ArrayList<>();
        for (int position = Math.max(0, first); position <= last && position < rows.size(); position++) {
            RecyclerView.ViewHolder holder = list.findViewHolderForAdapterPosition(position);
            Rect visibleRow = new Rect();
            if (holder == null || holder.getBindingAdapterPosition() != position
                    || !holder.itemView.getGlobalVisibleRect(visibleRow) || !visibleRow.intersect(visibleList)) continue;
            ChatMessage message = rows.get(position);
            if (!message.out && message.id > inReadCursor && (message.peerId == 0 || message.peerId == peerId)
                    && !attemptedReadIds.contains(message.id)) ids.add(message.id);
            if (ids.size() >= 100) break;
        }
        if (ids.isEmpty()) return;
        attemptedReadIds.addAll(ids);
        // Limit memory across long-lived chats without triggering requests merely to retry a failure.
        while (attemptedReadIds.size() > 5000) attemptedReadIds.remove(attemptedReadIds.iterator().next());
        markRead(ids);
    }

    protected void markRead(List<Long> ids) {
        if (ids.isEmpty()) return;
        final long requestSession = sessionGeneration;
        final long requestPinEpoch = com.vktea.pin.PinGuard.operationEpoch();
        final String requestUser = sessionUser;
        final long requestPeer = peerId;
        final android.content.Context app = getApplicationContext();
        StringBuilder messageIds = new StringBuilder();
        for (long id : ids) {
            if (messageIds.length() > 0) messageIds.append(',');
            messageIds.append(id);
        }
        synchronized (Session.class) {
            if (!visibleReadEligible || !com.vktea.pin.PinGuard.operationAllowed(app, requestPinEpoch) || requestSession != Session.generation()
                    || ChatPrivacyPreferences.hideReadReceipts(app, requestUser, requestPeer)) {
                attemptedReadIds.removeAll(ids);
                return;
            }
            readInFlight = true;
            lastReadAttemptAt = SystemClock.elapsedRealtime();
            VKApi.mutateGuarded(app, "messages.markAsRead", "message_ids=" + messageIds + "&peer_id=" + requestPeer,
                    new VKApi.Callback() {
                        @Override public void success(JSONObject response) {
                            if (requestSession != sessionGeneration) return;
                            readInFlight = false;
                            scheduleVisibleRead();
                        }
                        @Override public void error(Exception e) {
                            if (requestSession != sessionGeneration) return;
                            readInFlight = false;
                            if (e instanceof VKApi.RequestSuppressedException) attemptedReadIds.removeAll(ids);
                        }
                    }, () -> {
                        synchronized (Session.class) {
                            return visibleReadEligible && com.vktea.pin.PinGuard.operationAllowed(app, requestPinEpoch)
                                    && requestSession == Session.generation()
                                    && Session.isAuthorized(app) && Objects.equals(requestUser, Session.getUserId(app))
                                    && !ChatPrivacyPreferences.hideReadReceipts(app, requestUser, requestPeer);
                        }
                    });
        }
    }

    private void updateIncomingReadCursor(@androidx.annotation.Nullable JSONObject conversation, boolean requirePeer) {
        if (conversation == null) return;
        JSONObject peer = conversation.optJSONObject("peer");
        if (requirePeer && peer == null || peer != null && peer.optLong("id", 0) != peerId) return;
        Object raw = conversation.opt("in_read");
        if (!(raw instanceof Number)) return;
        double number = ((Number) raw).doubleValue();
        if (!Double.isFinite(number) || number < 0 || number > Long.MAX_VALUE || number != Math.rint(number)) return;
        inReadCursor = Math.max(inReadCursor, ((Number) raw).longValue());
        scheduleVisibleRead();
    }

    /** Планка закреплённого сообщения под шапкой чата + курсор прочитанного out_read. */
    private void loadPinnedMessage() {
        // ВАЖНО: messages.getConversations игнорирует peer_ids (отдаёт первый чат
        // списка) - закреп берём только через getConversationsById.
        final long requestSession = sessionGeneration;
        VKApi.get(this, "messages.getConversationsById",
                "peer_ids=" + peerId,
                new VKApi.Callback() {
            @Override public void success(JSONObject response) {
                if (!synchronizeSession() || requestSession != sessionGeneration) return;
                try {
                    org.json.JSONArray items = response.optJSONObject("response")
                            .optJSONArray("items");
                    if (items == null || items.length() == 0) return;
                    org.json.JSONObject conversation = items.getJSONObject(0);
                    if (items.length() == 1) updateIncomingReadCursor(conversation, true);
                    // Coffee: исходящее прочитано, когда его id <= conversation.out_read.
                    long outRead = conversation.optLong("out_read", 0);
                    if (outRead > 0 && adapter != null) {
                        runOnUiThread(() -> adapter.setReadCursor(outRead));
                    }
                    org.json.JSONObject settings = conversation.optJSONObject("chat_settings");
                    org.json.JSONObject pinned = settings == null
                            ? null : settings.optJSONObject("pinned_message");
                    if (pinned == null) return;
                    String text = pinned.optString("text", "").trim();
                    String label = text.isEmpty() ? "Вложение" : text;
                    long fromId = pinned.optLong("from_id", 0);
                    String name = "";
                    if (fromId > 0) {
                        String[] cached = PeerCache.load(ChatActivity.this, fromId);
                        if (cached != null) name = cached[0];
                    }
                    final String sender = name;
                    final String shown = label;
                    final long messageId = pinned.optLong("id", 0);
                    runOnUiThread(() -> {
                        android.view.View bar = findViewById(R.id.chat_pinned_bar);
                        android.widget.TextView view = findViewById(R.id.chat_pinned_text);
                        if (bar == null || view == null) return;
                        view.setText(sender.isEmpty() ? shown : sender + ": " + shown);
                        bar.setVisibility(android.view.View.VISIBLE);
                        bar.setOnClickListener(v -> scrollToMessage(messageId));
                    });
                } catch (Exception ignored) {
                }
            }
            @Override public void error(Exception e) { }
        });
    }

    private void scrollToMessage(long messageId) {
        if (messageId == 0) return;
        if (adapter != null) {
            int position = adapter.findMessagePosition(messageId);
            if (position >= 0 && list != null) {
                list.getLayoutManager().scrollToPosition(position);
                return;
            }
        }
        // Сообщения нет в последних 50 - подгружаем историю вокруг него и мотаем чат
        rewindToMessage(messageId);
    }

    private void rewindToMessage(long messageId) {
        VKApi.get(this, "messages.getHistory", "peer_id=" + peerId
                        + "&count=30&start_message_id=" + messageId + "&rev=0&extended=1&photo_sizes=1"
                        + "&fields=first_name,last_name,photo_200,photo_100,photo_50,online,last_seen",
                new VKApi.Callback() {
            @Override public void success(JSONObject response) {
                try {
                    List<ChatMessage> chunk = ChatHistoryParser.parse(response, peerId);
                    runOnUiThread(() -> {
                        rewoundMessages.clear();
                        rewoundMessages.addAll(chunk);
                        renderMessages();
                        int position = adapter.findMessagePosition(messageId);
                        if (position >= 0 && list != null && list.getLayoutManager() != null) {
                            ((androidx.recyclerview.widget.LinearLayoutManager)
                                    list.getLayoutManager())
                                    .scrollToPositionWithOffset(position, list.getHeight() / 3);
                        }
                    });
                } catch (Exception ignored) {
                }
            }
            @Override public void error(Exception e) { }
        }, "5.92");
    }

    @Override protected void onStart() {
        super.onStart();
        if (!synchronizeSession()) return;
        if (peerId != 0) {
            prefetchStickers();
            liveStarted = true;
            subscribeLiveUpdates();
            if (startedOnce) liveUpdates.onMessagesChanged();
            startedOnce = true;
        }
        updateReadEligibility();
    }

    @Override protected void onResume() {
        super.onResume();
        foregroundResumed = true;
        updateReadEligibility();
        if (fileSender != null) fileSender.onActivityResumed();
        if (voiceRecorder != null) voiceRecorder.onActivityResumed();
    }

    @Override protected void onSaveInstanceState(Bundle state) {
        if (fileSender != null) state.putBoolean("pin_file_picker_pending", fileSender.pickerPending());
        state.putBoolean("inline_stickers_visible", inlineStickersVisible);
        super.onSaveInstanceState(state);
    }

    @Override protected void onPause() {
        foregroundResumed = false;
        visibleReadEligible = false;
        readHandler.removeCallbacks(delayedVisibleRead);
        clearPendingVisibleRead();
        super.onPause();
    }

    @Override public void onWindowFocusChanged(boolean hasFocus) {
        super.onWindowFocusChanged(hasFocus);
        updateReadEligibility();
    }

    @Override protected void onStop() {
        liveStarted = false;
        visibleReadEligible = false;
        readHandler.removeCallbacks(delayedVisibleRead);
        clearPendingVisibleRead();
        unsubscribeLiveUpdates();
        clearTyping();
        if (voicePlayer != null) voicePlayer.close();
        if (chatAudioPlayer != null) chatAudioPlayer.close();
        if (voiceRecorder != null) voiceRecorder.close();
        super.onStop();
    }

    protected void subscribeLiveUpdates() { MessageLongPoll.get(this).addListener(liveUpdates); }
    protected void unsubscribeLiveUpdates() { MessageLongPoll.get(this).removeListener(liveUpdates); }

    @Override protected void onDestroy() {
        visibleReadEligible = false;
        if (privacyMenu != null) privacyMenu.dismiss();
        readHandler.removeCallbacks(delayedVisibleRead);
        clearPendingVisibleRead();
        getSharedPreferences("settings", MODE_PRIVATE).unregisterOnSharedPreferenceChangeListener(privacyUpdates);
        getSharedPreferences("chat_read_receipt_overrides", MODE_PRIVATE).unregisterOnSharedPreferenceChangeListener(privacyUpdates);
        Session.removeChangeListener(sessionUpdates);
        historyGeneration++;
        if (forwarder != null) forwarder.close();
        for (MessageForwarder send : textSends) send.close();
        textSends.clear();
        if (fileSender != null) fileSender.close();
        super.onDestroy();
    }

    private void loadHistory() { loadHistory(false); }

    private void loadHistory(boolean silent) {
        if (!synchronizeSession()) return;
        if (loading || peerId == 0) return;
        loading = true;
        final long requestGeneration = ++historyGeneration;
        final long requestSession = sessionGeneration;
        if (!silent) {
            loadingView.setVisibility(View.VISIBLE);
            stateView.setVisibility(View.GONE);
        }
        requestHistory(new VKApi.Callback() {
            @Override
            public void success(JSONObject response) {
                if (!historyCurrent(requestGeneration, requestSession)) return;
                try {
                    JSONObject data = response == null ? null : response.optJSONObject("response");
                    if (data == null || data.optJSONArray("items") == null) {
                        showHistoryError(silent, requestGeneration, requestSession);
                        return;
                    }
                    List<ChatMessage> messages = ChatHistoryParser.parse(response, peerId);
                    runOnUiThread(() -> {
                        if (!historyCurrent(requestGeneration, requestSession)) return;
                        loading = false;
                        loadingView.setVisibility(View.GONE);
                        JSONArray conversations = data.optJSONArray("conversations");
                        if (conversations != null && conversations.length() == 1)
                            updateIncomingReadCursor(conversations.optJSONObject(0), false);
                        boolean atEnd = adapter.getItemCount() == 0 ||
                                ((LinearLayoutManager) list.getLayoutManager()).findLastVisibleItemPosition()
                                        >= adapter.getItemCount() - 2;
                        historyMessages.clear();
                        historyMessages.addAll(messages);
                        renderMessages();
                        resolveUnknownAuthors(historyMessages);
                        updatePeer(data);
                        if (adapter.getItemCount() == 0) showState(R.string.chat_empty, false);
                        else {
                            stateView.setVisibility(View.GONE);
                            if (!silent || atEnd) list.scrollToPosition(adapter.getItemCount() - 1);
                        }
                        if (anchorMessageId != 0) {
                            final long anchor = anchorMessageId;
                            anchorMessageId = 0;
                            scrollToMessage(anchor);
                        }
                        scheduleVisibleRead();
                        if (livePending && liveStarted) { livePending = false; loadHistory(true); }
                    });
                } catch (Exception ignored) {
                        if (historyCurrent(requestGeneration, requestSession))
                            showHistoryError(silent, requestGeneration, requestSession);
                }
            }
            @Override public void error(Exception e) {
                if (historyCurrent(requestGeneration, requestSession))
                    showHistoryError(silent, requestGeneration, requestSession);
            }
        });
    }

    private boolean historyCurrent(long requestGeneration, long requestSession) {
        return synchronizeSession() && !isFinishing() && !isDestroyed()
                && requestGeneration == historyGeneration && requestSession == sessionGeneration;
    }

    /** A chat belongs to the account that opened it; never retain it after an account switch. */
    private boolean synchronizeSession() {
        if (sessionEnded || isFinishing() || isDestroyed()) return false;
        Session.Snapshot current = Session.snapshot(this);
        if (current.generation == sessionGeneration) return true;
        boolean sameUser = sessionUser != null && Objects.equals(sessionUser, current.userId)
                && current.token != null && !current.token.isEmpty();
        sessionGeneration = current.generation;
        visibleReadEligible = false;
        readHandler.removeCallbacks(delayedVisibleRead);
        inReadCursor = -1;
        readInFlight = false;
        lastReadAttemptAt = 0;
        attemptedReadIds.clear();
        historyGeneration++;
        loading = false;
        livePending = false;
        if (sameUser) {
            if (voiceRecorder != null) voiceRecorder.onSessionRefreshed();
            if (liveStarted && peerId != 0) loadHistory(true);
            return true;
        }
        sessionEnded = true;
        if (voicePlayer != null) voicePlayer.close();
        if (voiceRecorder != null) voiceRecorder.close();
        if (fileSender != null) fileSender.close();
        if (forwarder != null) { forwarder.close(); forwarder = null; }
        for (MessageForwarder send : textSends) send.close();
        textSends.clear();
        historyMessages.clear();
        localMessages.clear();
        draftBeforeEditing = null;
        clearComposerContext();
        if (adapter != null) adapter.replaceAll(Collections.emptyList());
        EditText input = findViewById(R.id.chat_input);
        if (input != null) input.setText("");
        if (peerName != null) peerName.setText("");
        clearTyping();
        baseStatusText = null;
        baseStatusVisibility = View.GONE;
        if (peerStatus != null) peerStatus.setVisibility(View.GONE);
        if (peerAvatar != null) MessageAvatars.clear(peerAvatar);
        finish();
        return false;
    }

    private void showHistoryError(boolean silent, long requestGeneration, long requestSession) {
        runOnUiThread(() -> {
            if (!historyCurrent(requestGeneration, requestSession)) return;
            loading = false;
            if (!silent || adapter.getItemCount() == 0) showState(R.string.chat_load_failed, true);
            if (livePending && liveStarted) { livePending = false; loadHistory(true); }
        });
    }

    private void showState(int text, boolean canRetry) {
        loadingView.setVisibility(View.GONE);
        stateText.setText(text);
        retry.setVisibility(canRetry ? View.VISIBLE : View.GONE);
        stateView.setVisibility(View.VISIBLE);
    }

    private void updatePeer(JSONObject data) {
        if (data == null) return;
        rememberNames(data.optJSONArray("profiles"));
        if (isSelfChat) return;
        JSONArray peers = data.optJSONArray(peerId < 0 ? "groups" : "profiles");
        if (peers == null) return;
        for (int i = 0; i < peers.length(); i++) {
            JSONObject peer = peers.optJSONObject(i);
            if (peer == null || peer.optLong("id") != Math.abs(peerId)) continue;
            String name = peerId < 0 ? peer.optString("name")
                    : (peer.optString("first_name") + " " + peer.optString("last_name")).trim();
            if (!name.isEmpty()) peerName.setText(name);
            bindPeerPhoto(MessageAvatars.photoUrl(peer));
            if (peer.optInt("online") == 1) {
                baseStatusText = getString(R.string.online_now);
                baseStatusVisibility = View.VISIBLE;
            } else {
                JSONObject seen = peer.optJSONObject("last_seen");
                long time = seen == null ? 0 : seen.optLong("time");
                baseStatusVisibility = time > 0 ? View.VISIBLE : View.GONE;
                baseStatusText = time > 0 ? getString(R.string.last_seen_fmt,
                        DateUtils.getRelativeTimeSpanString(time * 1000L,
                                System.currentTimeMillis(), DateUtils.MINUTE_IN_MILLIS)) : null;
            }
            renderPeerStatus();
            break;
        }
    }

    private void bindPeerPhoto(String photo) {
        MessageAvatars.bind(peerAvatar, peerId, photo, peerId < 0 || peerId >= 2_000_000_000L);
    }

    protected void sendMessage(String text) {
        if (!synchronizeSession()) return;
        if (editingMessageId > 0) {
            sendEdit(text);
            return;
        }
        stateView.setVisibility(View.GONE);
        ChatMessage message = new ChatMessage(--localId, true, 0, "", "", text,
                System.currentTimeMillis() / 1000L, Collections.emptyList(), -1,
                new ArrayList<>(barForwardMessages), null)
                .withSendStatus(ChatMessage.SendStatus.SENDING);
        LocalMessage local = new LocalMessage(message);
        localMessages.add(local);
        adapter.add(message);
        list.scrollToPosition(adapter.getItemCount() - 1);
        long replyTo = replyMessageId;
        List<Long> forwards = new ArrayList<>(barForwardIds);
        clearComposerContext();
        requestSend(text, replyTo, forwards, new VKApi.Callback() {
                    @Override public void success(JSONObject response) {
                        runOnUiThread(() -> {
                            if (!synchronizeSession()) return;
                            local.serverId = response == null ? 0 : response.optLong("response", 0);
                            local.message = local.message.withSendStatus(local.serverId > 0
                                    ? ChatMessage.SendStatus.NONE : ChatMessage.SendStatus.UNCONFIRMED);
                            renderMessages();
                        });
                    }
                    @Override public void error(Exception e) {
                        runOnUiThread(() -> {
                            if (!synchronizeSession()) return;
                            local.message = local.message.withSendStatus(ChatMessage.SendStatus.UNCONFIRMED);
                            renderMessages();
                            Toast.makeText(ChatActivity.this, R.string.send_failed, Toast.LENGTH_SHORT).show();
                        });
                    }
                });
    }

    private void sendEdit(String text) {
        long target = editingMessageId;
        long submittedRevision = composerRevision;
        long submittedSession = sessionGeneration;
        editInFlight = true;
        updateComposerSend();
        requestEdit(target, text, new MessageForwarder.Callback() {
            @Override public void complete(JSONObject response) {
                runOnUiThread(() -> {
                    if (!synchronizeSession()) return;
                    editInFlight = false;
                    if (submittedSession != sessionGeneration) {
                        updateComposerSend();
                        Toast.makeText(ChatActivity.this, R.string.send_failed, Toast.LENGTH_SHORT).show();
                        return;
                    }
                    if (editingMessageId == target && composerRevision == submittedRevision) {
                        cancelComposerContext();
                    }
                    updateComposerSend();
                    loadHistory(true);
                });
            }
            @Override public void failed() {
                runOnUiThread(() -> {
                    if (!synchronizeSession()) return;
                    editInFlight = false;
                    updateComposerSend();
                    Toast.makeText(ChatActivity.this, R.string.send_failed, Toast.LENGTH_SHORT).show();
                });
            }
            @Override public void apiError(int code) {
                runOnUiThread(() -> {
                    if (!synchronizeSession()) return;
                    editInFlight = false;
                    updateComposerSend();
                    Toast.makeText(ChatActivity.this, getString(R.string.chat_edit_failed_code, code),
                            Toast.LENGTH_LONG).show();
                });
            }
        });
    }

    protected void requestEdit(long target, String text, MessageForwarder.Callback callback) {
        MessageForwarder send = createMessageForwarder();
        textSends.add(send);
        send.editMessage(peerId, editingMessage != null && editingMessage.id == target ? editingMessage : null, text,
                new MessageForwarder.Callback() {
            @Override public void complete(JSONObject response) {
                textSends.remove(send);
                send.close();
                callback.complete(response);
            }
            @Override public void failed() {
                textSends.remove(send);
                send.close();
                callback.failed();
            }
            @Override public void apiError(int code) {
                textSends.remove(send);
                send.close();
                callback.apiError(code);
            }
        });
    }

    protected void requestSend(String text, long replyTo, List<Long> forwardIds, VKApi.Callback callback) {
        MessageForwarder send = createMessageForwarder();
        textSends.add(send);
        MessageForwarder.Callback result = new MessageForwarder.Callback() {
            @Override public void complete(JSONObject response) {
                textSends.remove(send);
                callback.success(response);
                send.close();
            }
            @Override public void failed() {
                textSends.remove(send);
                callback.error(new Exception("Send could not be confirmed"));
                send.close();
            }
        };
        if (text.trim().isEmpty() && !forwardIds.isEmpty()) send.send(peerId, forwardIds, result);
        else send.sendText(peerId, text, replyTo, forwardIds, result);
    }

    /** History may arrive after an explicit send; keep local rows until their server IDs appear. */
    private void renderMessages() {
        List<ChatMessage> displayed = new ArrayList<>(historyMessages);
        Set<Long> loadedIds = new HashSet<>();
        for (ChatMessage message : historyMessages) loadedIds.add(message.id);
        for (ChatMessage message : rewoundMessages) {
            if (!loadedIds.contains(message.id)) displayed.add(message);
        }
        for (LocalMessage local : localMessages) {
            if (local.serverId <= 0 || !loadedIds.contains(local.serverId)) displayed.add(local.message);
        }
        displayed.sort(Comparator.comparingLong(message -> message.date));
        adapter.replaceAll(displayed);
    }

    private static final class LocalMessage {
        ChatMessage message;
        long serverId;
        LocalMessage(ChatMessage message) { this.message = message; }
    }

    /** Авторы пересланных сообщений часто не приходят в history - догружаем одним запросом. */
    private void resolveUnknownAuthors(List<ChatMessage> messages) {
        Set<Long> users = new HashSet<>();
        Set<Long> groups = new HashSet<>();
        for (ChatMessage message : messages) collectUnknown(message, users, groups);
        users.remove(DialogsParser.selfId());
        if (users.isEmpty() && groups.isEmpty()) return;
        final long requestSession = sessionGeneration;
        if (!users.isEmpty()) {
            StringBuilder ids = new StringBuilder();
            for (Long id : users) { if (ids.length() > 0) ids.append(','); ids.append(id); }
            VKApi.get(this, "users.get", "user_ids=" + ids + "&fields=photo_100,first_name,last_name",
                    new VKApi.Callback() {
                @Override public void success(JSONObject response) {
                    runOnUiThread(() -> {
                        if (isFinishing() || isDestroyed() || requestSession != sessionGeneration) return;
                        applyResolvedIdentities(response.optJSONArray("response"), true);
                    });
                }
                @Override public void error(Exception e) { }
            });
        }
        if (!groups.isEmpty()) {
            StringBuilder ids = new StringBuilder();
            for (Long id : groups) { if (ids.length() > 0) ids.append(','); ids.append(id); }
            VKApi.get(this, "groups.getById", "group_ids=" + ids + "&fields=photo_100",
                    new VKApi.Callback() {
                @Override public void success(JSONObject response) {
                    runOnUiThread(() -> {
                        if (isFinishing() || isDestroyed() || requestSession != sessionGeneration) return;
                        JSONObject data = response.optJSONObject("response");
                        applyResolvedIdentities(data == null ? null : data.optJSONArray("groups"), false);
                    });
                }
                @Override public void error(Exception e) { }
            });
        }
    }

    private void collectUnknown(ChatMessage message, Set<Long> users, Set<Long> groups) {
        if (message.fromId != 0 && !message.authorKnown
                && !message.body.equals("Сообщение удалено") && !message.body.equals("Сообщение недоступно")) {
            if (message.fromId > 0) users.add(message.fromId);
            else groups.add(-message.fromId);
        }
        if (message.replyTo != null) collectUnknown(message.replyTo, users, groups);
        for (ChatMessage fwd : message.forwarded) collectUnknown(fwd, users, groups);
    }

    private void applyResolvedIdentities(JSONArray rows, boolean users) {
        if (rows == null) return;
        java.util.Map<Long, String[]> identities = new java.util.HashMap<>();
        for (int i = 0; i < rows.length(); i++) {
            JSONObject row = rows.optJSONObject(i);
            if (row == null) continue;
            long id = row.optLong("id", 0);
            if (id == 0) continue;
            String name = users
                    ? (row.optString("first_name", "") + " " + row.optString("last_name", "")).trim()
                    : row.optString("name", "");
            if (name.isEmpty()) continue;
            identities.put(users ? id : -id, new String[]{name, MessageAvatars.photoUrl(row)});
        }
        if (identities.isEmpty()) return;
        boolean changed = false;
        List<ChatMessage> updated = new ArrayList<>(historyMessages.size());
        for (ChatMessage message : historyMessages) {
            ChatMessage next = applyIdentity(message, identities);
            changed |= next != message;
            updated.add(next);
        }
        if (!changed) return;
        historyMessages.clear();
        historyMessages.addAll(updated);
        renderMessages();
    }

    private ChatMessage applyIdentity(ChatMessage message, java.util.Map<Long, String[]> identities) {
        boolean changed = false;
        String[] identity = identities.get(message.fromId);
        if (!message.authorKnown && identity != null) {
            message = message.withIdentity(identity[0], identity[1]);
            changed = true;
        }
        if (message.replyTo != null) {
            ChatMessage reply = applyIdentity(message.replyTo, identities);
            if (reply != message.replyTo) changed = true;
            // Immutable tree: rebuild is not supported, so quote updates apply on next parse.
        }
        List<ChatMessage> forwarded = message.forwarded;
        List<ChatMessage> updatedForwarded = null;
        for (int i = 0; i < forwarded.size(); i++) {
            ChatMessage fwd = applyIdentity(forwarded.get(i), identities);
            if (fwd != forwarded.get(i)) {
                if (updatedForwarded == null) updatedForwarded = new ArrayList<>(forwarded);
                updatedForwarded.set(i, fwd);
            }
        }
        if (updatedForwarded != null) {
            ChatMessage withFwd = new ChatMessage(message.id, message.out, message.fromId,
                    message.author, message.avatar, message.body, message.date, message.attachments,
                    message.readState, updatedForwarded, message.replyTo, true);
            message = message.sendStatus == ChatMessage.SendStatus.NONE
                    ? withFwd : withFwd.withSendStatus(message.sendStatus);
            changed = true;
        }
        return changed ? message : message;
    }

    private void openAttachment(ChatAttachment attachment) {
        if (!synchronizeSession()) return;
        if ("sticker".equals(attachment.type)) {
            if (composerHasContext() || editInFlight) {
                android.widget.Toast.makeText(this, R.string.stickers_clear_context, android.widget.Toast.LENGTH_SHORT).show();
            } else if (attachment.stickerPackId <= 0 && attachment.id <= 0) {
                android.widget.Toast.makeText(this, R.string.stickers_pack_unavailable, android.widget.Toast.LENGTH_SHORT).show();
            } else {
                openStickerPack(attachment.stickerPackId, attachment.id);
            }
            return;
        }
        if ("audio_message".equals(attachment.type)) {
            voicePlayer.toggle(attachment);
            return;
        }
        if ("audio".equals(attachment.type)) {
            if (chatAudioPlayer == null) chatAudioPlayer = new ChatAudioPlayer(this);
            chatAudioPlayer.play(attachment);
            return;
        }
        if (("video".equals(attachment.type) || "clip".equals(attachment.type)) && attachment.id != 0) {
            startActivity(new Intent(this, VideoPlayerActivity.class)
                    .putExtra("owner_id", attachment.ownerId).putExtra("video_id", attachment.id)
                    .putExtra("access_key", attachment.accessKey));
        } else if (("wall".equals(attachment.type) || "wall_reply".equals(attachment.type))
                && attachment.ownerId != 0 && attachment.id != 0) {
            com.vktea.feed.PostActivity.startById(this, attachment.ownerId, attachment.id);
        } else if (!attachment.url.isEmpty()
                && ("link".equals(attachment.type) || "story".equals(attachment.type))) {
            startActivity(new Intent(this, com.vktea.auth.AuthWebViewActivity.class)
                    .setData(android.net.Uri.parse(attachment.url)));
        } else if (ChatAttachmentActions.open(this, attachment)) {
            return;
        } else if (!attachment.previewUrl.isEmpty()) {
            ArrayList<String> photos = new ArrayList<>();
            ViewerPhoto metadata = attachment.viewerPhoto;
            photos.add(metadata != null && !metadata.url.isEmpty() ? metadata.url
                    : ("photo".equals(attachment.type) || "posted_photo".equals(attachment.type)) && !attachment.url.isEmpty()
                    ? attachment.url : attachment.previewUrl);
            PostPhotosRenderer.openViewer(this, photos, Collections.singletonList(metadata), 0);
        }
    }

    private void showMessageActions(ChatMessage message) {
        if (message.id <= 0) return;
        List<String> items = new ArrayList<>();
        List<Runnable> actions = new ArrayList<>();
        items.add(getString(R.string.chat_action_reply));
        actions.add(() -> attachReply(message));
        items.add(getString(R.string.chat_forward_action));
        actions.add(() -> chooseForwardRecipient(message.id));
        if (!message.body.trim().isEmpty()) {
            items.add(getString(R.string.chat_action_copy));
            actions.add(() -> copyMessageText(message));
        }
        if (canEditMessage(message)) {
            items.add(getString(R.string.chat_action_edit));
            actions.add(() -> startEditing(message));
        }
        items.add(getString(R.string.chat_action_delete));
        actions.add(() -> confirmDelete(Collections.singletonList(message)));
        if (peerId >= 2_000_000_000L && message.fromId > 0) {
            items.add(getString(R.string.chat_action_mention));
            actions.add(() -> insertMention(message));
        }
        items.add(getString(R.string.chat_action_select));
        actions.add(() -> {
            startSelectionMode();
            toggleSelection(message);
        });
        new AlertDialog.Builder(this).setTitle(R.string.chat_message_title)
                .setItems(items.toArray(new String[0]), (dialog, which) -> actions.get(which).run())
                .show();
    }

    /** Coffee canEditMessage: своё, моложе суток, без граффити/стикера/голосового/подарка. */
    private boolean canEditMessage(ChatMessage message) {
        if (!message.out || message.id <= 0 || message.sendStatus != ChatMessage.SendStatus.NONE) return false;
        if (System.currentTimeMillis() / 1000L - message.date > 86400) return false;
        for (ChatAttachment attachment : message.attachments) {
            String type = attachment.type;
            if ("sticker".equals(type) || "graffiti".equals(type)
                    || "audio_message".equals(type) || "gift".equals(type)) return false;
        }
        return true;
    }

    private void attachReply(ChatMessage message) {
        restoreDraftBeforeEditing();
        replyMessageId = message.id;
        editingMessageId = 0;
        barForwardIds.clear();
        barForwardMessages.clear();
        composerRevision++;
        showContextBar(R.drawable.ic_ab_forward,
                getString(R.string.chat_reply_attached_author, message.author));
        inputView.requestFocus();
        updateComposerSend();
    }

    /** Быстрая пересылка внутри чата: сообщение прикрепляется к полю ввода (Coffee WriteBar.addFwdMessages). */
    private void attachForwardToBar(ChatMessage message) {
        restoreDraftBeforeEditing();
        if (!barForwardIds.contains(message.id)) {
            barForwardIds.add(message.id);
            barForwardMessages.add(message);
        }
        editingMessageId = 0;
        replyMessageId = 0;
        composerRevision++;
        String label = barForwardIds.size() == 1 && !message.body.isEmpty()
                ? getString(R.string.chat_reply_attached_author, message.author)
                : getResources().getQuantityString(R.plurals.chat_forward_attached_messages,
                        barForwardIds.size(), barForwardIds.size());
        showContextBar(R.drawable.ic_ab_forward, label);
        inputView.requestFocus();
        updateComposerSend();
    }

    private void startEditing(ChatMessage message) {
        if (editingMessageId == 0) draftBeforeEditing = inputView.getText().toString();
        editingMessageId = message.id;
        editingMessage = message;
        replyMessageId = 0;
        barForwardIds.clear();
        barForwardMessages.clear();
        composerRevision++;
        inputView.setText(message.body);
        showContextBar(R.drawable.ic_chat_edit, getString(R.string.chat_editing));
        inputView.requestFocus();
        inputView.setSelection(inputView.getText().length());
    }

    private void showContextBar(int iconRes, String text) {
        contextIcon.setImageResource(iconRes);
        contextText.setText(text);
        contextBar.setVisibility(View.VISIBLE);
    }

    private void clearComposerContext() {
        replyMessageId = 0;
        editingMessageId = 0;
        editingMessage = null;
        barForwardIds.clear();
        barForwardMessages.clear();
        contextBar.setVisibility(View.GONE);
        composerRevision++;
        updateComposerSend();
    }

    private void restoreDraftBeforeEditing() {
        if (editingMessageId > 0 && draftBeforeEditing != null) {
            String draft = draftBeforeEditing;
            draftBeforeEditing = null;
            composerSilent = true;
            inputView.setText(draft);
            composerSilent = false;
            inputView.setSelection(inputView.length());
        }
    }

    private void cancelComposerContext() {
        restoreDraftBeforeEditing();
        clearComposerContext();
    }

    private void updateComposerSend() {
        if (inputView == null) return;
        View send = findViewById(R.id.chat_send);
        if (send == null) return;
        boolean canSend = peerId != 0 && !sessionEnded && !editInFlight
                && (!inputView.getText().toString().trim().isEmpty() || !barForwardIds.isEmpty());
        send.setEnabled(canSend);
        send.setAlpha(canSend ? 1f : .4f);
        View stickers = findViewById(R.id.chat_stickers);
        if (stickers != null) {
            boolean available = peerId != 0 && !sessionEnded && !editInFlight && !composerHasContext();
            stickers.setEnabled(available);
            stickers.setAlpha(available ? 1f : .4f);
            if (!available && inlineStickersVisible) setInlineStickersVisible(false);
        }
    }

    @Override public boolean canSendSticker() {
        return synchronizeSession() && !composerHasContext() && !editInFlight
                && !com.vktea.pin.PinGuard.isLocked(this);
    }

    @Override public void onStickerSent() {
        if (synchronizeSession()) onLiveMessagesChanged();
    }

    private boolean composerHasContext() {
        return replyMessageId > 0 || editingMessageId > 0 || !barForwardIds.isEmpty();
    }

    private void copyMessageText(ChatMessage message) {
        android.content.ClipboardManager clipboard =
                (android.content.ClipboardManager) getSystemService(CLIPBOARD_SERVICE);
        if (clipboard == null) return;
        clipboard.setPrimaryClip(android.content.ClipData.newPlainText("VK Tea", message.body));
        Toast.makeText(this, R.string.chat_text_copied, Toast.LENGTH_SHORT).show();
    }

    private void insertMention(ChatMessage message) {
        String mention = "[id" + message.fromId + "|" + message.author + "], ";
        inputView.getText().insert(inputView.getSelectionStart(), mention);
        inputView.requestFocus();
    }

    private void openAuthorProfile(long fromId) {
        if (fromId == 0 || fromId >= 2_000_000_000L) return;
        startActivity(new Intent(this, com.vktea.MainActivity.class)
                .putExtra(com.vktea.MainActivity.EXTRA_OPEN_PROFILE, fromId));
    }

    private void openPeerInfo() {
        if (peerId == 0 || !synchronizeSession()) return;
        if (peerId >= 2_000_000_000L || com.vktea.ui.AppearanceSettings.isStyleB(this)) openChatInfo();
        else openAuthorProfile(peerId);
    }

    /** Границы для офлайн-проверок: сведения о беседе и поиск открываются без сети. */
    protected void openChatInfo() {
        startActivity(new Intent(this, com.vktea.msg.info.ChatInfoActivity.class)
                .putExtra(com.vktea.msg.info.ChatInfoActivity.EXTRA_PEER_ID, peerId)
                .putExtra(com.vktea.msg.info.ChatInfoActivity.EXTRA_TITLE, peerName.getText()));
    }

    protected void openChatSearch() {
        startActivity(new Intent(this, com.vktea.msg.info.ChatSearchActivity.class)
                .putExtra(com.vktea.msg.info.ChatSearchActivity.EXTRA_PEER_ID, peerId)
                .putExtra(com.vktea.msg.info.ChatSearchActivity.EXTRA_TITLE, peerName.getText()));
    }

    /** Граница для офлайн-проверок: «Вложения» диалога в классической теме. */
    protected void openAttachments() {
        startActivity(new Intent(this, com.vktea.msg.info.ChatAttachmentsActivity.class)
                .putExtra(com.vktea.msg.info.ChatAttachmentsActivity.EXTRA_PEER_ID, peerId));
    }

    private void confirmDelete(List<ChatMessage> targets) {
        List<Long> ids = new ArrayList<>();
        boolean allOwn = true;
        boolean allFresh = true;
        for (ChatMessage message : targets) {
            if (message.id > 0) ids.add(message.id);
            if (!message.out) allOwn = false;
            if (System.currentTimeMillis() / 1000L - message.date > 86400) allFresh = false;
        }
        if (ids.isEmpty()) return;
        android.view.View custom = getLayoutInflater().inflate(R.layout.dialog_delete_messages, null);
        android.widget.TextView text = custom.findViewById(R.id.delete_message_text);
        text.setText(ids.size() == 1 ? getString(R.string.chat_delete_confirm_one)
                : getString(R.string.chat_delete_confirm_many, ids.size()));
        android.widget.CheckBox forAll = custom.findViewById(R.id.delete_for_all);
        boolean canDeleteForAll = allOwn && allFresh && !isSelfChat;
        forAll.setVisibility(canDeleteForAll ? View.VISIBLE : View.GONE);
        new AlertDialog.Builder(this)
                .setTitle(R.string.chat_delete_title)
                .setView(custom)
                .setPositiveButton(R.string.chat_action_delete, (dialog, which) ->
                        deleteMessages(ids, canDeleteForAll && forAll.isChecked()))
                .setNegativeButton(android.R.string.cancel, null)
                .show();
    }

    private void deleteMessages(List<Long> ids, boolean deleteForAll) {
        MessageForwarder operation = createMessageForwarder();
        textSends.add(operation);
        MessageForwarder.Callback callback = new MessageForwarder.Callback() {
            @Override public void complete(JSONObject response) {
                runOnUiThread(() -> {
                    textSends.remove(operation);
                    if (!synchronizeSession()) return;
                    Toast.makeText(ChatActivity.this, R.string.chat_delete_done, Toast.LENGTH_SHORT).show();
                    loadHistory(true);
                });
                operation.close();
            }
            @Override public void failed() {
                runOnUiThread(() -> {
                    textSends.remove(operation);
                    if (!synchronizeSession()) return;
                    Toast.makeText(ChatActivity.this, R.string.chat_delete_failed, Toast.LENGTH_LONG).show();
                });
                operation.close();
            }
            @Override public void apiError(int code) {
                operation.close();
                if (code == 924 && deleteForAll) {
                    // VK отказал удалять для всех (например, получатель успел прочитать
                    // или диалог с самим собой) - удаляем хотя бы для себя.
                    runOnUiThread(() -> {
                        textSends.remove(operation);
                        if (synchronizeSession()) deleteMessages(ids, false);
                    });
                    return;
                }
                runOnUiThread(() -> {
                    textSends.remove(operation);
                    if (!synchronizeSession()) return;
                    Toast.makeText(ChatActivity.this, code == 924
                            ? R.string.chat_delete_for_all_denied : R.string.chat_delete_failed,
                            Toast.LENGTH_LONG).show();
                });
            }
        };
        operation.deleteMessages(ids, deleteForAll, callback);
    }

    /** Меню одного сообщения; в классике открывается и тапом, и долгим нажатием. */
    protected void openMessageMenu(ChatMessage message) { showMessageActions(message); }

    private void toggleSelection(ChatMessage message) {
        if (selectionMode == null || message.id <= 0) return;
        if (selectedIds.contains(message.id)) selectedIds.remove(message.id);
        else selectedIds.add(message.id);
        if (selectedIds.isEmpty()) {
            if (selectionMode != null) selectionMode.finish();
            return;
        }
        selectionMode.setTitle(getString(R.string.chat_selected_n, selectedIds.size()));
        adapter.setSelectedIds(new HashSet<>(selectedIds));
    }

    private void startSelectionMode() {
        if (selectionMode != null) return;
        selectedIds.clear();
        selectionMode = startSupportActionMode(new androidx.appcompat.view.ActionMode.Callback() {
            @Override public boolean onCreateActionMode(androidx.appcompat.view.ActionMode mode, android.view.Menu menu) {
                mode.getMenuInflater().inflate(R.menu.chat_selection, menu);
                return true;
            }
            @Override public boolean onPrepareActionMode(androidx.appcompat.view.ActionMode mode, android.view.Menu menu) {
                return true;
            }
            @Override public boolean onActionItemClicked(androidx.appcompat.view.ActionMode mode, android.view.MenuItem item) {
                List<ChatMessage> selected = new ArrayList<>();
                for (ChatMessage message : adapter.currentMessages()) {
                    if (selectedIds.contains(message.id)) selected.add(message);
                }
                int id = item.getItemId();
                if (id == R.id.selection_copy && selected.size() == 1) {
                    copyMessageText(selected.get(0));
                    mode.finish();
                    return true;
                }
                if (id == R.id.selection_forward) {
                    List<Long> ids = new ArrayList<>();
                    for (ChatMessage message : selected) ids.add(message.id);
                    mode.finish();
                    chooseForwardRecipients(ids);
                    return true;
                }
                if (id == R.id.selection_delete) {
                    mode.finish();
                    confirmDelete(selected);
                    return true;
                }
                return false;
            }
            @Override public void onDestroyActionMode(androidx.appcompat.view.ActionMode mode) {
                selectionMode = null;
                selectedIds.clear();
                adapter.setSelectedIds(null);
                adapter.setSelectionMode(false);
            }
        });
        adapter.setSelectionMode(true);
        selectionMode.setTitle(getString(R.string.chat_selected_n, 1));
    }

    private void showAttachmentActions(ChatAttachment attachment) {
        boolean wall = ("wall".equals(attachment.type) || "wall_reply".equals(attachment.type))
                && attachment.ownerId != 0 && attachment.id != 0;
        if (!wall && !"doc".equals(attachment.type) && !"link".equals(attachment.type)
                && !"article".equals(attachment.type)) return;
        List<String> items = new ArrayList<>();
        List<Runnable> actions = new ArrayList<>();
        if (wall) {
            items.add(getString(R.string.chat_forward_action));
            actions.add(() -> chooseWallRecipient(attachment));
            items.add(getString(R.string.chat_doc_open));
            actions.add(() -> com.vktea.feed.PostActivity.startById(this,
                    attachment.ownerId, attachment.id));
        }
        if (!attachment.url.isEmpty()) {
            items.add(getString(R.string.chat_doc_download));
            actions.add(() -> downloadAttachment(attachment));
            if (!wall) {
                items.add(getString(R.string.chat_doc_open));
                actions.add(() -> ChatAttachmentActions.open(this, attachment));
            }
            items.add(getString(R.string.chat_doc_share));
            actions.add(() -> shareAttachmentLink(attachment));
        }
        if (items.isEmpty()) return;
        new AlertDialog.Builder(this)
                .setItems(items.toArray(new String[0]), (dialog, which) -> actions.get(which).run())
                .show();
    }

    /** Пересылка поста как вложения wall{owner}_{id} выбранному получателю. */
    private void chooseWallRecipient(ChatAttachment attachment) {
        if (forwardBusy) return;
        forwardBusy = true;
        if (forwarder != null) forwarder.close();
        MessageForwarder operation = createMessageForwarder();
        forwarder = operation;
        operation.recipients(new MessageForwarder.Callback() {
            @Override public void complete(JSONObject response) {
                if (isFinishing() || isDestroyed() || forwarder != operation) return;
                JSONObject data = response.optJSONObject("response");
                if (data == null || data.optJSONArray("items") == null) { failed(); return; }
                List<Dialog> dialogs = DialogsParser.parse(response);
                if (dialogs.isEmpty()) {
                    forwardBusy = false;
                    Toast.makeText(ChatActivity.this, R.string.chat_forward_no_recipients,
                            Toast.LENGTH_SHORT).show();
                    return;
                }
                String[] titles = new String[dialogs.size()];
                for (int i = 0; i < dialogs.size(); i++) titles[i] = dialogs.get(i).title;
                new AlertDialog.Builder(ChatActivity.this).setTitle(R.string.chat_forward_choose)
                        .setItems(titles, (dialog, which) -> {
                            forwardBusy = false;
                            String payload = "wall" + attachment.ownerId + "_" + attachment.id;
                            if (!attachment.accessKey.isEmpty()) payload += "_" + attachment.accessKey;
                            operation.sendAttachment(dialogs.get(which).peerId, payload,
                                    new MessageForwarder.Callback() {
                                        @Override public void complete(JSONObject result) {
                                            if (!isFinishing() && !isDestroyed())
                                                Toast.makeText(ChatActivity.this,
                                                        R.string.chat_forward_sent,
                                                        Toast.LENGTH_SHORT).show();
                                            operation.close();
                                        }
                                        @Override public void failed() {
                                            if (!isFinishing() && !isDestroyed())
                                                Toast.makeText(ChatActivity.this,
                                                        R.string.chat_forward_send_failed,
                                                        Toast.LENGTH_LONG).show();
                                            operation.close();
                                        }
                                    });
                        })
                        .setNegativeButton(android.R.string.cancel,
                                (dialog, which) -> { forwardBusy = false; operation.close(); })
                        .setOnCancelListener(dialog -> { forwardBusy = false; operation.close(); })
                        .show();
            }
            @Override public void failed() {
                forwardBusy = false;
                operation.close();
                if (!isFinishing() && !isDestroyed())
                    Toast.makeText(ChatActivity.this, R.string.chat_forward_load_failed,
                            Toast.LENGTH_SHORT).show();
            }
        });
    }

    /** Coffee DocAttachView: файлы без превью скачиваются в Downloads через DownloadManager. */
    private void downloadAttachment(ChatAttachment attachment) {
        if (attachment.url.isEmpty()) return;
        try {
            String name = attachment.title == null || attachment.title.trim().isEmpty()
                    ? "vk-tea-file" : attachment.title.replaceAll("[/\\\\:*?\"<>|]", "_");
            android.app.DownloadManager.Request request = new android.app.DownloadManager.Request(
                    android.net.Uri.parse(attachment.url))
                    .setTitle(name)
                    .setDestinationInExternalPublicDir(
                            android.os.Environment.DIRECTORY_DOWNLOADS, name)
                    .setNotificationVisibility(android.app.DownloadManager.Request.VISIBILITY_VISIBLE_NOTIFY_COMPLETED);
            request.allowScanningByMediaScanner();
            android.app.DownloadManager manager = (android.app.DownloadManager)
                    getSystemService(DOWNLOAD_SERVICE);
            if (manager == null) throw new IllegalStateException();
            manager.enqueue(request);
            Toast.makeText(this, R.string.chat_doc_downloading, Toast.LENGTH_SHORT).show();
        } catch (Exception e) {
            Toast.makeText(this, R.string.chat_doc_download_failed, Toast.LENGTH_SHORT).show();
        }
    }

    private void shareAttachmentLink(ChatAttachment attachment) {
        android.content.Intent intent = new android.content.Intent(android.content.Intent.ACTION_SEND)
                .setType("text/plain")
                .putExtra(android.content.Intent.EXTRA_TEXT, attachment.url);
        try {
            startActivity(android.content.Intent.createChooser(intent, getString(R.string.chat_doc_share)));
        } catch (Exception ignored) {
            Toast.makeText(this, R.string.chat_attachment_open_failed, Toast.LENGTH_SHORT).show();
        }
    }

    private void chooseForwardRecipient(long messageId) {
        chooseForwardRecipients(Collections.singletonList(messageId));
    }

    private void chooseForwardRecipients(List<Long> messageIds) {
        if (forwardBusy) return;
        forwardBusy = true;
        if (forwarder != null) forwarder.close();
        MessageForwarder operation = createMessageForwarder();
        forwarder = operation;
        operation.recipients(new MessageForwarder.Callback() {
            @Override public void complete(JSONObject response) {
                if (isFinishing() || isDestroyed() || forwarder != operation) return;
                JSONObject data = response.optJSONObject("response");
                if (data == null || data.optJSONArray("items") == null) { failed(); return; }
                List<Dialog> dialogs = DialogsParser.parse(response);
                if (dialogs.isEmpty()) {
                    forwardBusy = false;
                    Toast.makeText(ChatActivity.this, R.string.chat_forward_no_recipients, Toast.LENGTH_SHORT).show();
                    return;
                }
                String[] titles = new String[dialogs.size()];
                for (int i = 0; i < dialogs.size(); i++) titles[i] = dialogs.get(i).title;
                new AlertDialog.Builder(ChatActivity.this).setTitle(R.string.chat_forward_choose)
                        .setItems(titles, (dialog, which) -> {
                            forwardBusy = false;
                            long destination = dialogs.get(which).peerId;
                            if (destination == peerId && messageIds.size() >= 1) {
                                // Coffee: пересылка в текущий диалог прикрепляется к полю ввода.
                                for (Long id : messageIds) {
                                    ChatMessage source = adapter.findMessage(id);
                                    if (source != null) attachForwardToBar(source);
                                }
                                return;
                            }
                            sendForward(operation, destination, messageIds);
                        })
                        .setNegativeButton(android.R.string.cancel, (dialog, which) -> forwardBusy = false)
                        .setOnCancelListener(dialog -> forwardBusy = false).show();
            }
            @Override public void failed() {
                forwardBusy = false;
                if (!isFinishing() && !isDestroyed() && forwarder == operation)
                    Toast.makeText(ChatActivity.this, R.string.chat_forward_load_failed, Toast.LENGTH_SHORT).show();
            }
        });
    }

    private void sendForward(MessageForwarder operation, long destination, List<Long> messageIds) {
        operation.send(destination, messageIds, new MessageForwarder.Callback() {
            @Override public void complete(JSONObject response) {
                forwardBusy = false;
                if (!isFinishing() && !isDestroyed()) Toast.makeText(ChatActivity.this,
                        R.string.chat_forward_sent, Toast.LENGTH_SHORT).show();
            }
            @Override public void failed() {
                forwardBusy = false;
                if (!isFinishing() && !isDestroyed()) Toast.makeText(ChatActivity.this,
                        R.string.chat_forward_send_failed, Toast.LENGTH_LONG).show();
            }
        });
    }

}
