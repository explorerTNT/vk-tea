package com.vktea.msg;

import static org.junit.Assert.*;

import android.app.Application;

import com.vktea.auth.Session;

import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.annotation.Config;

import java.util.Arrays;
import java.util.List;

/** Synthetic repository only: binding again simulates the restored dialog. */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 28)
public class StickerPanelViewModelTest {
    private Application application;
    private FakeRepository repo;
    private StickerPanelViewModel model;
    private final StickerItem item = new StickerItem(17, "");

    @Before public void setup() {
        application = RuntimeEnvironment.getApplication();
        Session.save(application, "synthetic-token", "12", "synthetic-secret");
        repo = new FakeRepository();
        model = new StickerPanelViewModel(application, repo);
    }
    @After public void close() { model.onCleared(); }

    @Test public void recreationAndRepeatedTapsDoNotRepeatLoadOrSend() {
        model.bind(42); assertEquals(1, repo.loads);
        repo.loadCallback.success(Arrays.asList(new StickerPack(1, "Synthetic", Arrays.asList(item))));
        model.send(item); model.send(item); model.bind(42);
        assertEquals(1, repo.loads); assertEquals(1, repo.sends);
        assertNotEquals(0, repo.randomId);
        assertTrue(model.state().getValue().sending);
        repo.sendCallback.success(101L);
        assertTrue(model.state().getValue().sent);
        assertTrue(model.consumeSent()); assertFalse(model.consumeSent());
    }

    @Test public void unconfirmedSendRequiresAnotherExplicitTap() {
        model.bind(42);
        repo.loadCallback.success(Arrays.asList(new StickerPack(1, "Synthetic", Arrays.asList(item))));
        model.send(item);
        repo.sendCallback.error(StickerError.UNCONFIRMED);
        assertEquals(StickerError.UNCONFIRMED, model.state().getValue().error);
        model.bind(42);
        assertEquals(1, repo.sends);
        model.send(item);
        assertEquals(2, repo.sends);
    }

    @Test public void changedSessionCancelsOldSendAndNewPanelCanLoad() {
        model.bind(42);
        repo.loadCallback.success(Arrays.asList(new StickerPack(1, "Synthetic", Arrays.asList(item))));
        model.send(item);
        Session.save(application, "different-synthetic-token", "13", "");
        assertFalse(model.checkSession());
        assertEquals(StickerError.AUTH, model.state().getValue().error);
        assertTrue(model.state().getValue().sessionUncertain);
        repo.sendCallback.success(101L);
        assertFalse(model.consumeSent()); assertTrue(repo.canceled > 0);
        model.onCleared();
        repo = new FakeRepository(); model = new StickerPanelViewModel(application, repo);
        model.bind(42);
        assertEquals(1, repo.loads);
    }

    private static final class FakeRepository implements StickerRepository {
        int loads, sends, canceled, randomId;
        Callback<List<StickerPack>> loadCallback;
        Callback<Long> sendCallback;
        @Override public Request load(Callback<List<StickerPack>> callback) {
            loads++; loadCallback = callback; return () -> canceled++;
        }
        @Override public Request send(long peerId, long stickerId, int id, Callback<Long> callback) {
            assertEquals(42, peerId); assertEquals(17, stickerId);
            sends++; randomId = id; sendCallback = callback; return () -> canceled++;
        }
        @Override public void close() { }
    }
}
