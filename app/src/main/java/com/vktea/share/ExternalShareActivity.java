package com.vktea.share;

import android.app.Application;
import android.content.Context;
import android.content.Intent;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.text.Editable;
import android.text.InputFilter;
import android.text.TextWatcher;
import android.view.Gravity;
import android.view.View;
import android.widget.Button;
import android.widget.EditText;
import android.widget.HorizontalScrollView;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import androidx.activity.OnBackPressedCallback;
import androidx.annotation.NonNull;
import androidx.appcompat.app.AppCompatActivity;
import androidx.lifecycle.AndroidViewModel;
import androidx.lifecycle.LiveData;
import androidx.lifecycle.MutableLiveData;
import androidx.lifecycle.ViewModelProvider;

import com.bumptech.glide.Glide;
import com.google.android.material.bottomsheet.BottomSheetDialog;
import com.vktea.R;
import com.vktea.auth.Session;
import com.vktea.feed.PhotoShareRepository;
import com.vktea.feed.PhotoSocialError;
import com.vktea.msg.MessageAvatars;

import java.io.File;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Locale;
import java.util.Objects;
import java.util.UUID;

/** The external Android share entry point; nothing is uploaded before confirmation. */
public class ExternalShareActivity extends com.vktea.ui.TeaActivity {
    private BottomSheetDialog sheet;
    private Model model;
    private TextView status, destination;
    private EditText text, query;
    private LinearLayout root, choices, targets, previews;
    private Button back, confirm, retry;
    private boolean binding, destroying;
    private List<Target> renderedTargets;
    private List<File> renderedFiles;

    @Override protected void onCreate(Bundle savedState) {
        super.onCreate(savedState);
        if (com.vktea.pin.PinGuard.interceptExternal(this, getIntent())) return;
        model = createModel();
        String savedId = savedState == null ? null : savedState.getString("external_share_attempt_id");
        model.start(getIntent(), savedId);
        buildSheet();
        model.state().observe(this, this::render);
        getOnBackPressedDispatcher().addCallback(this, new OnBackPressedCallback(true) {
            @Override public void handleOnBackPressed() { goBack(); }
        });
    }

    protected Model createModel() { return new ViewModelProvider(this).get(Model.class); }

    @Override protected void onResume() {
        super.onResume();
        if (model != null) model.checkSession();
    }

    @Override protected void onSaveInstanceState(@NonNull Bundle out) {
        if (model != null) out.putString("external_share_attempt_id", model.attemptId());
        super.onSaveInstanceState(out);
    }

    private void buildSheet() {
        boolean styleB = com.vktea.ui.AppearanceSettings.isStyleB(this);
        sheet = new BottomSheetDialog(this, styleB ? R.style.Theme_VKTea_PhotoShareB : R.style.Theme_VKTea_PhotoShare);
        root = column(); root.setPadding(dp(20), dp(14), dp(20), dp(14));
        TextView heading = label("Поделиться в VK Tea", 20);
        root.addView(heading);

        text = new EditText(this); text.setHint("Текст или ссылка"); text.setMinLines(2); text.setMaxLines(5);
        if (styleB) ShareStyleB.field(text);
        text.setFilters(new InputFilter[]{new InputFilter.LengthFilter(65536)});
        text.addTextChangedListener(watch(value -> { if (!binding) model.setText(value); }));
        root.addView(text, new LinearLayout.LayoutParams(-1, -2));
        HorizontalScrollView gallery = new HorizontalScrollView(this); gallery.setFillViewport(false);
        previews = new LinearLayout(this); previews.setOrientation(LinearLayout.HORIZONTAL);
        gallery.addView(previews); root.addView(gallery, new LinearLayout.LayoutParams(-1, dp(88)));

        choices = column();
        LinearLayout first = row();
        first.addView(choice("На своей стене", () -> model.choose(Kind.OWN_WALL)), weighted());
        first.addView(choice("Стена сообщества", () -> model.choose(Kind.COMMUNITY)), weighted());
        choices.addView(first);
        LinearLayout second = row();
        second.addView(choice("Друзья", () -> model.choose(Kind.FRIENDS)), weighted());
        second.addView(choice("Диалоги", () -> model.choose(Kind.DIALOG)), weighted());
        choices.addView(second); root.addView(choices);

        back = choice("‹ Назад к выбору", this::goBack); root.addView(back);
        destination = label("", 16); root.addView(destination);
        query = new EditText(this); query.setSingleLine(true); query.setHint("Поиск");
        if (styleB) ShareStyleB.field(query);
        query.addTextChangedListener(watch(value -> { if (!binding) model.setQuery(value); }));
        root.addView(query, new LinearLayout.LayoutParams(-1, -2));
        ScrollView scroll = new ScrollView(this); targets = column(); scroll.addView(targets);
        root.addView(scroll, new LinearLayout.LayoutParams(-1, dp(200)));
        status = label("", 14); root.addView(status);
        retry = choice("Повторить загрузку списка", () -> model.retryLookup()); root.addView(retry);
        confirm = choice("Отправить", () -> model.submit());
        if (styleB) ShareStyleB.confirm(confirm);
        root.addView(confirm);
        ScrollView surface = new ScrollView(this); surface.setFillViewport(false); surface.addView(root);
        sheet.setContentView(surface);
        sheet.setOnDismissListener(dialog -> { if (!destroying) finish(); });
        sheet.show();
        if (styleB) ShareStyleB.sheet(sheet);
    }

    private void render(State s) {
        if (s == null || isFinishing() || destroying) return;
        if (s.done) {
            Toast.makeText(this, s.kind == Kind.OWN_WALL || s.kind == Kind.COMMUNITY ? "Опубликовано" : "Отправлено", Toast.LENGTH_SHORT).show();
            finish(); return;
        }
        boolean selecting = s.kind != null && s.target == null;
        boolean composing = s.kind != null && s.target != null;
        boolean usable = s.ready && !s.busy && !s.locked;
        binding = true;
        setText(text, s.text); setText(query, s.query);
        binding = false;
        text.setEnabled(usable);
        choices.setVisibility(s.kind == null && usable ? View.VISIBLE : View.GONE);
        back.setVisibility(s.kind != null && !s.busy && !s.locked ? View.VISIBLE : View.GONE);
        query.setVisibility(selecting ? View.VISIBLE : View.GONE);
        query.setEnabled(usable && !s.loading);
        View scroll = (View) targets.getParent();
        scroll.setVisibility(selecting ? View.VISIBLE : View.GONE);
        destination.setVisibility(s.kind == null ? View.GONE : View.VISIBLE);
        destination.setText(composing ? (s.kind == Kind.OWN_WALL ? "На своей стене" :
                (s.kind == Kind.COMMUNITY ? "Стена сообщества: " : "Получатель: ") + s.target.title) :
                s.kind == Kind.COMMUNITY ? "Выберите сообщество" : s.kind == Kind.FRIENDS ? "Выберите друга" : "Выберите диалог");
        status.setText(s.message);
        status.setVisibility(s.message.isEmpty() ? View.GONE : View.VISIBLE);
        retry.setVisibility(selecting && s.lookupFailed && usable ? View.VISIBLE : View.GONE);
        confirm.setVisibility(composing ? View.VISIBLE : View.GONE);
        confirm.setEnabled(composing && usable && (!s.text.trim().isEmpty() || !s.files.isEmpty()));
        confirm.setText(s.kind == Kind.OWN_WALL || s.kind == Kind.COMMUNITY ? "Опубликовать" : "Отправить");
        sheet.setCancelable(!s.busy); sheet.setCanceledOnTouchOutside(!s.busy);
        sheet.getBehavior().setDraggable(!s.busy);
        if (renderedFiles != s.files) renderFiles(s.files);
        if (renderedTargets != s.targets) renderTargets(s.targets);
    }

    private void renderFiles(List<File> files) {
        for (int i = 0; i < previews.getChildCount(); i++) Glide.with(this).clear(previews.getChildAt(i));
        previews.removeAllViews(); renderedFiles = files;
        for (File file : files) {
            ImageView image = new ImageView(this); image.setContentDescription("Фотография во вложении");
            image.setScaleType(ImageView.ScaleType.CENTER_CROP); image.setPadding(0, 0, dp(6), 0);
            previews.addView(image, new LinearLayout.LayoutParams(dp(84), dp(80)));
            Glide.with(this).load(file).centerCrop().into(image);
        }
    }

    private void renderTargets(List<Target> values) {
        for (int i = 0; i < targets.getChildCount(); i++) {
            View child = targets.getChildAt(i);
            if (child instanceof LinearLayout && ((LinearLayout) child).getChildAt(0) instanceof ImageView)
                MessageAvatars.clear((ImageView) ((LinearLayout) child).getChildAt(0));
        }
        targets.removeAllViews(); renderedTargets = values;
        for (Target target : values) {
            LinearLayout item = row(); item.setGravity(Gravity.CENTER_VERTICAL); item.setPadding(0, dp(6), 0, dp(6));
            item.setClickable(true); item.setFocusable(true);
            ImageView avatar = new ImageView(this); avatar.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
            item.addView(avatar, new LinearLayout.LayoutParams(dp(44), dp(44)));
            MessageAvatars.bindDialog(avatar, target.id, target.photo, target.id < 0 || target.id >= 2_000_000_000L || model.kind == Kind.COMMUNITY);
            TextView title = label(target.title, 16); title.setPadding(dp(12), 0, 0, 0); item.addView(title);
            item.setOnClickListener(v -> model.select(target)); targets.addView(item);
            if (com.vktea.ui.AppearanceSettings.isStyleB(this)) com.vktea.ui.StyleBCards.card(item, false, 0, 4);
        }
    }

    private void goBack() {
        State state = model.state().getValue();
        if (state == null || state.busy) return;
        if (state.locked || state.kind == null) finish(); else model.back();
    }
    private LinearLayout column() { LinearLayout v = new LinearLayout(this); v.setOrientation(LinearLayout.VERTICAL); return v; }
    private LinearLayout row() { LinearLayout v = new LinearLayout(this); v.setOrientation(LinearLayout.HORIZONTAL); return v; }
    private LinearLayout.LayoutParams weighted() { return new LinearLayout.LayoutParams(0, -2, 1); }
    private Button choice(String title, Runnable action) {
        Button b = new Button(this); b.setText(title); b.setOnClickListener(v -> action.run());
        if (com.vktea.ui.AppearanceSettings.isStyleB(this)) ShareStyleB.choice(b);
        return b;
    }
    private TextView label(String value, int size) { TextView v = new TextView(this); v.setText(value); v.setTextSize(size); return v; }
    private int dp(int value) { return Math.round(value * getResources().getDisplayMetrics().density); }
    private static void setText(EditText input, String value) {
        if (!input.getText().toString().equals(value)) { input.setText(value); input.setSelection(value.length()); }
    }
    private interface Change { void changed(String value); }
    private static TextWatcher watch(Change change) { return new TextWatcher() {
        @Override public void beforeTextChanged(CharSequence s, int start, int count, int after) { }
        @Override public void onTextChanged(CharSequence s, int start, int before, int count) { change.changed(s.toString()); }
        @Override public void afterTextChanged(Editable s) { }
    }; }
    @Override protected void onDestroy() {
        destroying = true;
        if (sheet != null) { sheet.setOnDismissListener(null); sheet.dismiss(); }
        super.onDestroy();
    }

    enum Kind { OWN_WALL, COMMUNITY, FRIENDS, DIALOG }
    static final class Target {
        final long id; final String title, photo;
        Target(long id, String title, String photo) { this.id = id; this.title = title == null ? "" : title; this.photo = photo == null ? "" : photo; }
    }
    static final class State {
        final Kind kind; final Target target; final List<Target> targets; final List<File> files;
        final boolean ready, busy, loading, locked, lookupFailed, done;
        final String text, query, message;
        State(Model m) {
            kind = m.kind; target = m.target; targets = m.targets; files = m.files();
            ready = m.ready; busy = m.busy; loading = m.loading; locked = m.locked;
            lookupFailed = m.lookupFailed; done = m.done; text = m.text; query = m.query; message = m.message;
        }
    }

    interface Transport {
        boolean send(ExternalShareSender.Destination destination, long target, String text, List<File> files,
                     ExternalShareSender.Callback callback);
        void close();
    }
    interface Loader {
        void load(Context context, Intent intent, LoadCallback callback);
    }
    interface LoadCallback {
        void complete(ExternalShareDraft.Copied result, ExternalShareDraft.Error error);
    }

    public static final class Model extends AndroidViewModel {
        private static final String ATTEMPTS = "external_share_attempts";
        private static final long ATTEMPT_TTL = 7L * 24 * 60 * 60 * 1000;
        private final MutableLiveData<State> state = new MutableLiveData<>();
        private final Handler main = new Handler(Looper.getMainLooper());
        private final PhotoShareRepository repository;
        private final Transport sender;
        private final Loader loader;
        private ExternalShareDraft.Copied draft;
        private PhotoShareRepository.Request lookup;
        private List<Target> targets = Collections.emptyList(), allTargets = Collections.emptyList();
        private Kind kind; private Target target;
        private String text = "", query = "", message = "Подготовка…", id;
        private String token, secret, user;
        private boolean started, ready, busy, loading, locked, lookupFailed, done, cleared;
        private int generation;
        private long sessionGeneration;
        private Runnable deferred;
        public Model(@NonNull Application app) {
            this(app, PhotoShareRepository.create(app), transport(app), Model::loadDraft);
        }
        Model(Application app, PhotoShareRepository repository, Transport sender, Loader loader) {
            super(app); this.repository = repository; this.sender = sender; this.loader = loader;
        }
        private static Transport transport(Context context) {
            ExternalShareSender sender = new ExternalShareSender(context);
            return new Transport() {
                @Override public boolean send(ExternalShareSender.Destination destination, long target, String text,
                                              List<File> files, ExternalShareSender.Callback callback) {
                    return sender.send(destination, target, text, files, callback);
                }
                @Override public void close() { sender.close(); }
            };
        }
        private static void loadDraft(Context context, Intent intent, LoadCallback callback) {
            new Thread(() -> {
                ExternalShareDraft.Copied copied = null; ExternalShareDraft.Error error = null;
                try { copied = ExternalShareDraft.parse(context, intent).copyToCache(context); }
                catch (ExternalShareDraft.ShareException e) { error = e.code(); }
                catch (RuntimeException ignored) { error = ExternalShareDraft.Error.UNAVAILABLE; }
                final ExternalShareDraft.Copied result = copied; final ExternalShareDraft.Error failure = error;
                new Handler(Looper.getMainLooper()).post(() -> callback.complete(result, failure));
            }, "external-share-copy").start();
        }
        LiveData<State> state() { return state; }
        String attemptId() { return id; }
        List<File> files() { return draft == null ? Collections.emptyList() : draft.files(); }

        void start(Intent intent, String savedId) {
            if (started) return;
            started = true; id = savedId == null ? UUID.randomUUID().toString() : savedId;
            Context context = getApplication();
            if (savedId != null && context.getSharedPreferences(ATTEMPTS, Context.MODE_PRIVATE).contains(savedId)) {
                locked = true; message = "Отправка могла завершиться. Проверьте стену или диалог перед повтором."; publish(); return;
            }
            token = Session.getToken(context); secret = Session.getSecret(context); user = Session.getUserId(context); sessionGeneration = Session.generation();
            if (token == null || token.isEmpty()) { locked = true; message = "Для отправки сначала войдите в VK Tea."; publish(); return; }
            publish();
            loader.load(context, intent, (result, failure) -> {
                    if (cleared || !sameSession()) {
                        if (result != null) result.close();
                        if (!cleared) sessionChanged();
                        return;
                    }
                    if (result == null) {
                        locked = true;
                        if (failure == ExternalShareDraft.Error.UNSUPPORTED_IMAGE) message = "Поддерживаются только изображения JPEG и PNG";
                        else if (failure == ExternalShareDraft.Error.TOO_LARGE) message = "Изображение больше 20 МБ";
                        else if (failure == ExternalShareDraft.Error.TOO_MANY_IMAGES) message = "Можно отправить не больше 10 изображений";
                        else message = "Не удалось открыть содержимое. Попробуйте поделиться ещё раз.";
                    }
                    else { draft = result; text = result.text(); ready = true; message = "Выберите, куда отправить"; }
                    publish();
            });
        }
        void checkSession() { if (started && token != null && !cleared && !sameSession()) sessionChanged(); }
        private boolean sameSession() {
            Context c = getApplication();
            return sessionGeneration == Session.generation() && Objects.equals(token, Session.getToken(c))
                    && Objects.equals(secret, Session.getSecret(c)) && Objects.equals(user, Session.getUserId(c));
        }
        private void sessionChanged() {
            boolean sending = busy;
            cancelLookup(); sender.close(); busy = false; ready = false; locked = true;
            if (draft != null) { draft.close(); draft = null; }
            text = ""; targets = allTargets = Collections.emptyList(); target = null;
            message = sending ? "Не удалось подтвердить отправку. Проверьте место назначения в прежнем аккаунте."
                    : "Аккаунт изменился. Поделитесь содержимым ещё раз."; publish();
        }
        void setText(String value) { if (ready && !busy && !locked) text = value; }
        void choose(Kind value) {
            if (!ready || busy || locked || !sameSession()) { checkSession(); return; }
            cancelLookup(); kind = value; target = null; query = ""; targets = allTargets = Collections.emptyList(); lookupFailed = false;
            if (value == Kind.OWN_WALL) { target = new Target(0, "Своя стена", ""); message = "Проверьте содержимое и подтвердите публикацию"; publish(); }
            else load(false);
        }
        void back() {
            if (busy || locked) return;
            cancelLookup();
            if (target != null && kind != Kind.OWN_WALL) { target = null; message = "Выберите получателя"; }
            else { kind = null; target = null; query = ""; targets = allTargets = Collections.emptyList(); message = "Выберите, куда отправить"; }
            publish();
        }
        void select(Target value) {
            if (busy || locked || loading || !targets.contains(value)) return;
            target = value; message = "Проверьте содержимое и подтвердите отправку"; publish();
        }
        void setQuery(String value) {
            if (busy || locked || kind == null || target != null || value.equals(query)) return;
            query = value;
            if (kind == Kind.DIALOG) load(true); else {
                filter(); message = targets.isEmpty() ? "Ничего не найдено" : "Выберите получателя"; publish();
            }
        }
        void retryLookup() { if (!busy && !locked && kind != null && target == null) load(false); }
        private void load(boolean debounce) {
            cancelLookup(); final int op = generation; final Kind expected = kind; loading = true; lookupFailed = false;
            targets = Collections.emptyList(); message = "Загрузка списка…"; publish();
            deferred = () -> {
                deferred = null;
                if (expected == Kind.COMMUNITY) lookup = repository.communities(new PhotoShareRepository.Callback<List<PhotoShareRepository.Community>>() {
                    @Override public void success(List<PhotoShareRepository.Community> values) {
                        List<Target> result = new ArrayList<>(); for (PhotoShareRepository.Community v : values) if (v.id > 0) result.add(new Target(v.id, v.title, v.photo));
                        loaded(op, expected, result);
                    }
                    @Override public void error(PhotoSocialError e) { failed(op, expected); }
                });
                else {
                    PhotoShareRepository.Callback<List<PhotoShareRepository.Recipient>> callback = new PhotoShareRepository.Callback<List<PhotoShareRepository.Recipient>>() {
                        @Override public void success(List<PhotoShareRepository.Recipient> values) {
                            List<Target> result = new ArrayList<>(); for (PhotoShareRepository.Recipient v : values) if (v.peerId != 0) result.add(new Target(v.peerId, v.title, v.photo));
                            loaded(op, expected, result);
                        }
                        @Override public void error(PhotoSocialError e) { failed(op, expected); }
                    };
                    lookup = expected == Kind.FRIENDS ? repository.friends("", callback) : repository.recipients(query.trim(), callback);
                }
            };
            if (debounce) main.postDelayed(deferred, 300); else deferred.run();
        }
        private boolean current(int op, Kind expected) { return !cleared && !locked && generation == op && kind == expected && target == null && sameSession(); }
        private void loaded(int op, Kind expected, List<Target> values) {
            if (!current(op, expected)) { checkSession(); return; }
            lookup = null; loading = false; allTargets = Collections.unmodifiableList(values); filter();
            message = targets.isEmpty() ? "Ничего не найдено" : "Выберите получателя"; publish();
        }
        private void failed(int op, Kind expected) {
            if (!current(op, expected)) { checkSession(); return; }
            lookup = null; loading = false; lookupFailed = true; message = "Не удалось загрузить список"; publish();
        }
        private void filter() {
            if (kind == Kind.DIALOG) { targets = allTargets; return; }
            String needle = query.trim().toLowerCase(Locale.ROOT); List<Target> matches = new ArrayList<>();
            for (Target item : allTargets) if (item.title.toLowerCase(Locale.ROOT).contains(needle)) matches.add(item);
            targets = Collections.unmodifiableList(matches);
        }
        private void cancelLookup() {
            generation++; loading = false;
            if (deferred != null) main.removeCallbacks(deferred); deferred = null;
            if (lookup != null) lookup.cancel(); lookup = null;
        }
        void submit() {
            if (!ready || busy || locked || kind == null || target == null || (text.trim().isEmpty() && files().isEmpty())) return;
            if (!sameSession()) { sessionChanged(); return; }
            Context c = getApplication();
            android.content.SharedPreferences prefs = c.getSharedPreferences(ATTEMPTS, Context.MODE_PRIVATE);
            android.content.SharedPreferences.Editor edit = prefs.edit();
            long now = System.currentTimeMillis();
            for (java.util.Map.Entry<String, ?> item : prefs.getAll().entrySet())
                if (item.getValue() instanceof Long && now - (Long) item.getValue() > ATTEMPT_TTL) edit.remove(item.getKey());
            if (!edit.putLong(id, now).commit()) { message = "Не удалось подготовить отправку"; publish(); return; }
            busy = true; message = "Отправка…"; publish();
            ExternalShareSender.Destination dest = kind == Kind.OWN_WALL ? ExternalShareSender.Destination.OWN_WALL
                    : kind == Kind.COMMUNITY ? ExternalShareSender.Destination.COMMUNITY : ExternalShareSender.Destination.DIALOG;
            boolean accepted = sender.send(dest, target.id, text, files(), result -> {
                if (cleared) return;
                if (!sameSession() || result == ExternalShareSender.Result.SESSION_CHANGED) { sessionChanged(); return; }
                busy = false;
                if (result == ExternalShareSender.Result.SUCCESS) { done = true; message = ""; }
                else if (result == ExternalShareSender.Result.UNKNOWN) {
                    locked = true; message = "Результат неизвестен. Проверьте стену или диалог перед повтором.";
                } else message = "Не удалось отправить. Проверьте соединение и повторите вручную.";
                publish();
            });
            if (!accepted) { busy = false; message = "Не удалось начать отправку"; publish(); }
        }
        private void publish() { if (!cleared) state.setValue(new State(this)); }
        @Override protected void onCleared() {
            cleared = true; cancelLookup(); repository.close(); sender.close();
            if (draft != null) { draft.close(); draft = null; }
            token = secret = user = text = "";
        }
    }
}
