package com.vktea.share;

import static org.junit.Assert.*;

import android.content.Context;
import android.content.Intent;
import android.view.View;
import android.view.ViewGroup;
import android.widget.Button;
import android.widget.EditText;
import androidx.lifecycle.ViewModel;
import androidx.lifecycle.ViewModelProvider;
import com.google.android.material.bottomsheet.BottomSheetDialog;
import com.vktea.feed.PhotoShareRepository;
import java.io.File;
import java.util.List;
import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.Robolectric;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.android.controller.ActivityController;
import org.robolectric.annotation.Config;
import org.robolectric.annotation.LooperMode;
import org.robolectric.shadows.ShadowDialog;

/** Exercises the real bottom sheet with a synthetic session and no network operations. */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 28)
@LooperMode(LooperMode.Mode.PAUSED)
public class ExternalShareActivityTest {
    private ActivityController<OfflineExternalShare> controller;
    private final FakeTransport transport = new FakeTransport();

    @Before public void setup() {
        Context context = RuntimeEnvironment.getApplication();
        context.getSharedPreferences("session", Context.MODE_PRIVATE).edit().clear()
                .putString("access_token", "synthetic-token").putString("user_id", "1").putString("secret", "").commit();
        context.getSharedPreferences("external_share_attempts", Context.MODE_PRIVATE).edit().clear().commit();
        OfflineExternalShare.transport = transport;
    }
    @After public void cleanup() {
        if (controller != null) controller.close();
        OfflineExternalShare.transport = null;
        Context context = RuntimeEnvironment.getApplication();
        context.getSharedPreferences("session", Context.MODE_PRIVATE).edit().clear().commit();
        context.getSharedPreferences("external_share_attempts", Context.MODE_PRIVATE).edit().clear().commit();
        context.getSharedPreferences("appearance", Context.MODE_PRIVATE).edit().remove("style_b").commit();
    }
    @Test public void styleBExternalShareStillNeedsExplicitPublish() {
        Context context = RuntimeEnvironment.getApplication();
        context.getSharedPreferences("appearance", Context.MODE_PRIVATE).edit().putBoolean("style_b", true).commit();
        Intent intent = new Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, "Synthetic share text");
        controller = Robolectric.buildActivity(OfflineExternalShare.class, intent).setup();
        BottomSheetDialog sheet = (BottomSheetDialog) ShadowDialog.getLatestDialog();
        View container = sheet.findViewById(com.google.android.material.R.id.design_bottom_sheet);
        assertNotNull(container.getBackground());
        View root = sheet.getWindow().getDecorView();
        findText(root, "На своей стене", Button.class).performClick();
        assertEquals(0, transport.calls);
        Button confirm = findText(root, "Опубликовать", Button.class);
        assertNotNull(confirm);
        assertTrue(confirm.getBackground().isStateful());
        confirm.performClick();
        assertEquals(1, transport.calls);
        assertEquals(ExternalShareSender.Destination.OWN_WALL, transport.destination);
    }
    @Test public void opensBottomSheetWithContentAndDestinationsWithoutSending() {
        Intent intent = new Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, "Synthetic share text");
        controller = Robolectric.buildActivity(OfflineExternalShare.class, intent).setup();
        assertTrue(ShadowDialog.getLatestDialog() instanceof BottomSheetDialog);
        BottomSheetDialog sheet = (BottomSheetDialog) ShadowDialog.getLatestDialog();
        assertTrue(sheet.isShowing());
        View root = sheet.getWindow().getDecorView();
        assertNotNull(findText(root, "Synthetic share text", EditText.class));
        assertNotNull(findText(root, "На своей стене", Button.class));
        assertNotNull(findText(root, "Стена сообщества", Button.class));
        assertNotNull(findText(root, "Друзья", Button.class));
        assertNotNull(findText(root, "Диалоги", Button.class));
        assertEquals(0, transport.calls);
        findText(root, "На своей стене", Button.class).performClick();
        assertEquals(0, transport.calls);
        Button confirm = findText(root, "Опубликовать", Button.class);
        assertNotNull(confirm); assertTrue(confirm.isEnabled());
        confirm.performClick(); confirm.performClick();
        assertEquals(1, transport.calls);
        assertEquals(ExternalShareSender.Destination.OWN_WALL, transport.destination);
    }
    private static <T extends android.widget.TextView> T findText(View view, String expected, Class<T> type) {
        if (type.isInstance(view) && expected.contentEquals(type.cast(view).getText()) && view.getVisibility() == View.VISIBLE)
            return type.cast(view);
        if (view instanceof ViewGroup) {
            ViewGroup group = (ViewGroup) view;
            for (int i = 0; i < group.getChildCount(); i++) {
                T found = findText(group.getChildAt(i), expected, type);
                if (found != null) return found;
            }
        }
        return null;
    }
    public static class OfflineExternalShare extends ExternalShareActivity {
        static FakeTransport transport;
        @Override protected Model createModel() {
            return new ViewModelProvider(this, new ViewModelProvider.Factory() {
                @Override @SuppressWarnings("unchecked") public <T extends ViewModel> T create(Class<T> type) {
                    PhotoShareRepository repository = new PhotoShareRepository() {
                        @Override public Request recipients(String query, Callback<List<Recipient>> callback) {
                            throw new AssertionError("Unexpected network lookup");
                        }
                        @Override public void close() { }
                    };
                    Loader loader = (context, intent, callback) -> {
                        try { callback.complete(ExternalShareDraft.parse(context, intent).copyToCache(context), null); }
                        catch (ExternalShareDraft.ShareException e) { callback.complete(null, e.code()); }
                    };
                    return (T) new Model(getApplication(), repository, transport, loader);
                }
            }).get(Model.class);
        }
    }
    static final class FakeTransport implements ExternalShareActivity.Transport {
        int calls; ExternalShareSender.Destination destination;
        @Override public boolean send(ExternalShareSender.Destination destination, long target, String text,
                                      List<File> files, ExternalShareSender.Callback callback) {
            calls++; this.destination = destination; return true;
        }
        @Override public void close() { }
    }
}
