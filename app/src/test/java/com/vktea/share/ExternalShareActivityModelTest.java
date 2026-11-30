package com.vktea.share;

import static org.junit.Assert.*;

import android.app.Application;
import android.content.Context;
import android.content.Intent;
import androidx.lifecycle.ViewModel;
import androidx.lifecycle.ViewModelProvider;
import androidx.lifecycle.ViewModelStore;
import com.vktea.feed.PhotoShareRepository;
import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.annotation.Config;
import org.robolectric.annotation.LooperMode;
import java.io.File;
import java.util.Collections;
import java.util.List;

@RunWith(RobolectricTestRunner.class)
@Config(sdk = 28)
@LooperMode(LooperMode.Mode.PAUSED)
public class ExternalShareActivityModelTest {
    private final Application app = RuntimeEnvironment.getApplication();
    private final ViewModelStore store = new ViewModelStore();
    private final FakeRepository repository = new FakeRepository();
    private final FakeTransport transport = new FakeTransport();
    private ExternalShareActivity.Model model;

    @Before public void setup() {
        app.getSharedPreferences("session", Context.MODE_PRIVATE).edit().clear()
                .putString("access_token", "synthetic-token").putString("user_id", "1").putString("secret", "").commit();
        app.getSharedPreferences("external_share_attempts", Context.MODE_PRIVATE).edit().clear().commit();
        model = provider().get(ExternalShareActivity.Model.class);
        model.start(new Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, "synthetic link"), null);
        assertTrue(state().ready);
    }
    @After public void cleanup() {
        store.clear();
        app.getSharedPreferences("session", Context.MODE_PRIVATE).edit().clear().commit();
        app.getSharedPreferences("external_share_attempts", Context.MODE_PRIVATE).edit().clear().commit();
    }
    @Test public void recipientSelectionWaitsForConfirmationAndRotationDoesNotRepeatSend() {
        model.choose(ExternalShareActivity.Kind.DIALOG);
        repository.dialogs.success(Collections.singletonList(new PhotoShareRepository.Recipient(7, "Synthetic recipient", "")));
        model.select(state().targets.get(0));
        assertEquals(0, transport.calls);
        model.submit(); model.submit();
        assertEquals(1, transport.calls); assertEquals(7, transport.target);
        assertEquals(ExternalShareSender.Destination.DIALOG, transport.destination);
        assertTrue(state().busy);
        ExternalShareActivity.Model afterRotation = provider().get(ExternalShareActivity.Model.class);
        assertSame(model, afterRotation);
        afterRotation.start(new Intent(), model.attemptId());
        assertEquals(1, transport.calls); assertTrue(state().busy);
        transport.callback.onResult(ExternalShareSender.Result.SUCCESS);
        assertTrue(state().done);
    }
    @Test public void recreatedProcessLocksPreviouslyAttemptedShare() {
        model.choose(ExternalShareActivity.Kind.OWN_WALL);
        model.submit();
        String savedId = model.attemptId();
        store.clear();
        FakeTransport newTransport = new FakeTransport();
        ExternalShareActivity.Model restored = new ExternalShareActivity.Model(app, new FakeRepository(), newTransport, loader());
        restored.start(new Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, "synthetic link"), savedId);
        assertTrue(restored.state().getValue().locked);
        restored.submit(); assertEquals(0, newTransport.calls);
    }
    @Test public void unknownResultNeverRepeatsAutomaticallyOrOnConfirm() {
        model.choose(ExternalShareActivity.Kind.OWN_WALL); model.submit();
        transport.callback.onResult(ExternalShareSender.Result.UNKNOWN);
        assertTrue(state().locked); model.submit();
        assertEquals(1, transport.calls);
    }
    private ExternalShareActivity.State state() { return model.state().getValue(); }
    private ExternalShareActivity.Loader loader() {
        return (context, intent, callback) -> {
            try { callback.complete(ExternalShareDraft.parse(context, intent).copyToCache(context), null); }
            catch (ExternalShareDraft.ShareException e) { callback.complete(null, e.code()); }
        };
    }
    private ViewModelProvider provider() {
        return new ViewModelProvider(store, new ViewModelProvider.Factory() {
            @Override @SuppressWarnings("unchecked") public <T extends ViewModel> T create(Class<T> type) {
                return (T) new ExternalShareActivity.Model(app, repository, transport, loader());
            }
        });
    }
    static final class FakeTransport implements ExternalShareActivity.Transport {
        int calls; long target; ExternalShareSender.Destination destination; ExternalShareSender.Callback callback;
        @Override public boolean send(ExternalShareSender.Destination destination, long target, String text,
                                      List<File> files, ExternalShareSender.Callback callback) {
            calls++; this.destination = destination; this.target = target; this.callback = callback; return true;
        }
        @Override public void close() { }
    }
    static final class FakeRepository implements PhotoShareRepository {
        Callback<List<Recipient>> dialogs;
        @Override public Request recipients(String query, Callback<List<Recipient>> callback) { dialogs = callback; return () -> { }; }
        @Override public void close() { }
    }
}
