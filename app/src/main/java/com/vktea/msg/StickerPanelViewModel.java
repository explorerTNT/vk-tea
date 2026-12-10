package com.vktea.msg;

import android.app.Application;

import androidx.annotation.NonNull;
import androidx.lifecycle.AndroidViewModel;
import androidx.lifecycle.LiveData;
import androidx.lifecycle.MutableLiveData;

import com.vktea.auth.Session;

import java.security.SecureRandom;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Objects;

/** Dialog-scoped so recreation never reissues a selected sticker. */
public final class StickerPanelViewModel extends AndroidViewModel {
    static final class State {
        final List<StickerPack> packs;
        final boolean loading, sending, sent, sessionUncertain;
        final StickerError error;
        final StickerDiagnostic diagnostic;
        State(List<StickerPack> packs, boolean loading, boolean sending, boolean sent, boolean sessionUncertain, StickerError error, StickerDiagnostic diagnostic) {
            this.packs = Collections.unmodifiableList(new ArrayList<>(packs));
            this.loading = loading; this.sending = sending; this.sent = sent; this.sessionUncertain = sessionUncertain; this.error = error; this.diagnostic = diagnostic;
        }
    }
    private final StickerRepository repository;
    private final MutableLiveData<State> state = new MutableLiveData<>();
    private final List<StickerPack> packs = new ArrayList<>();
    private final Runnable sessionListener = this::checkSession;
    private Session.Snapshot session;
    private StickerRepository.Request loadRequest, sendRequest;
    private long peerId;
    private boolean loading, sending, sent, started, sessionInvalid, sessionUncertain;
    private StickerError error;
    private StickerDiagnostic diagnostic;
    private long sendEvent;
    private long consumedEvent;

    public StickerPanelViewModel(@NonNull Application application) {
        this(application, StickerRepository.create(application));
    }
    StickerPanelViewModel(Application application, StickerRepository repository) {
        super(application);
        this.repository = repository;
        Session.addChangeListener(sessionListener);
        publish();
    }
    LiveData<State> state() { return state; }
    void bind(long peer) {
        if (started) {
            if (peer != peerId) invalidate();
            else checkSession();
            return;
        }
        started = true;
        peerId = peer;
        session = Session.snapshot(getApplication());
        if (peer == 0 || !valid(session)) { invalidate(); return; }
        load(false);
    }
    void load() { load(true); }
    private void load(boolean retry) {
        if (!checkSession() || loading || sending) return;
        loading = true; error = null; diagnostic = null; sent = false; publish();
        StickerRepository.Callback<List<StickerPack>> callback = new StickerRepository.Callback<List<StickerPack>>() {
            @Override public void success(List<StickerPack> value) {
                if (!checkSession()) return;
                loading = false; packs.clear();
                if (value != null) packs.addAll(value);
                publish();
            }
            @Override public void error(StickerError failure) { error(failure, null); }
            @Override public void error(StickerError failure, StickerDiagnostic details) {
                if (!checkSession()) return;
                loading = false; error = failure; diagnostic = details; publish();
            }
        };
        loadRequest = retry ? repository.retry(callback) : repository.load(callback);
    }
    void send(StickerItem sticker) {
        if (!checkSession() || loading || sending || sticker == null || !contains(sticker.id)) return;
        int randomId;
        do { randomId = new SecureRandom().nextInt(); } while (randomId == 0);
        sending = true; sent = false; error = null; diagnostic = null; publish();
        sendRequest = repository.send(peerId, sticker.id, randomId, new StickerRepository.Callback<Long>() {
            @Override public void success(Long id) {
                if (!checkSession()) return;
                sending = false;
                if (id == null || id <= 0) { error = StickerError.UNCONFIRMED; }
                else { sent = true; sendEvent++; }
                publish();
            }
            @Override public void error(StickerError failure) {
                if (!checkSession()) return;
                if (failure == StickerError.AUTH) { invalidate(); return; }
                sending = false; error = failure; publish();
            }
        });
    }
    boolean consumeSent() {
        if (sendEvent == consumedEvent) return false;
        consumedEvent = sendEvent;
        return true;
    }
    boolean checkSession() {
        if (!started || sessionInvalid) return false;
        Session.Snapshot now = Session.snapshot(getApplication());
        if (!valid(now) || session.generation != now.generation || !Objects.equals(session.userId, now.userId)
                || !Objects.equals(session.token, now.token) || !Objects.equals(session.secret, now.secret)) {
            invalidate(); return false;
        }
        return true;
    }
    private static boolean valid(Session.Snapshot value) {
        return value != null && value.userId != null && !value.userId.isEmpty()
                && value.token != null && !value.token.isEmpty();
    }
    private boolean contains(long id) {
        if (id <= 0) return false;
        for (StickerPack pack : packs) for (StickerItem sticker : pack.stickers) if (sticker.id == id) return true;
        return false;
    }
    private void invalidate() {
        if (sessionInvalid) return;
        sessionInvalid = true; sessionUncertain = sending; loading = false; sending = false; sent = false;
        if (loadRequest != null) loadRequest.cancel();
        if (sendRequest != null) sendRequest.cancel();
        packs.clear(); error = StickerError.AUTH; diagnostic = null; publish();
    }
    private void publish() { state.setValue(new State(packs, loading, sending, sent, sessionUncertain, error, diagnostic)); }
    @Override protected void onCleared() {
        Session.removeChangeListener(sessionListener);
        if (loadRequest != null) loadRequest.cancel();
        if (sendRequest != null) sendRequest.cancel();
        repository.close();
        super.onCleared();
    }
}
