package com.vktea.pin;

import static org.junit.Assert.*;
import static org.robolectric.Shadows.shadowOf;

import android.content.Context;
import android.content.Intent;
import android.net.Uri;

import com.vktea.MainActivity;
import com.vktea.api.VKApi;
import com.vktea.auth.AuthWebViewActivity;
import com.vktea.auth.Session;
import com.vktea.share.ExternalShareActivity;

import java.lang.reflect.Field;
import java.util.ArrayList;
import java.util.Arrays;

import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.Robolectric;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.android.controller.ActivityController;
import org.robolectric.annotation.Config;
import org.robolectric.annotation.Implementation;
import org.robolectric.annotation.Implements;
import org.robolectric.annotation.LooperMode;

/** Real entry activities, synthetic intents; any VK API request fails the test. */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 28, shadows = PinExportedEntryTest.NoVkNetwork.class)
@LooperMode(LooperMode.Mode.PAUSED)
public class PinExportedEntryTest {
    @Implements(VKApi.class)
    public static class NoVkNetwork {
        @Implementation protected static void get(Context context, String method, String params, VKApi.Callback callback) {
            throw new AssertionError("Unexpected VK request while locked");
        }
        @Implementation protected static void get(Context context, String method, String params, VKApi.Callback callback, String version) {
            throw new AssertionError("Unexpected VK request while locked");
        }
    }
    private ActivityController<?> first, second;

    @Before public void setup() {
        Context context = RuntimeEnvironment.getApplication();
        Session.save(context, "synthetic-token", "41");
        PinGuard.resetForTests();
        PinGuard.setStateReaderForTests(ignored -> PinStore.State.ENABLED);
    }

    @After public void cleanup() {
        if (second != null) second.close();
        if (first != null) first.close();
        PinGuard.resetForTests();
    }

    @Test public void launcherAndVkIdRedirectDeferBeforeCreatingPrivateHandlers() throws Exception {
        Context context = RuntimeEnvironment.getApplication();
        Intent launch = new Intent(Intent.ACTION_MAIN).setClass(context, MainActivity.class);
        ActivityController<MainActivity> main = Robolectric.buildActivity(MainActivity.class, launch).create();
        first = main;
        assertTrue(main.get().isFinishing());
        assertNull(field(MainActivity.class, main.get(), "menu"));
        assertNull(field(MainActivity.class, main.get(), "artistSearchNavigation"));
        Intent mainPrompt = shadowOf(main.get()).getNextStartedActivity();
        assertNotNull(mainPrompt);
        assertEquals(PinActivity.class.getName(), mainPrompt.getComponent().getClassName());

        Uri redirect = Uri.parse("vk2274003://vk.ru/blank.html?code=synthetic-code&state=invalid");
        Intent callback = new Intent(Intent.ACTION_VIEW, redirect).setClass(context, AuthWebViewActivity.class);
        ActivityController<AuthWebViewActivity> auth = Robolectric.buildActivity(AuthWebViewActivity.class, callback).create();
        second = auth;
        assertTrue(auth.get().isFinishing());
        assertNull(field(AuthWebViewActivity.class, auth.get(), "requests"));
        assertNull(field(AuthWebViewActivity.class, auth.get(), "authClient"));
        assertNull(field(AuthWebViewActivity.class, auth.get(), "webView"));
        Intent authPrompt = shadowOf(auth.get()).getNextStartedActivity();
        assertNotNull(authPrompt);
        assertEquals(PinActivity.class.getName(), authPrompt.getComponent().getClassName());
        assertTrue(PinGuard.unlock());
        PinGuard.resumePending(auth.get(), authPrompt);
        Intent restored = shadowOf(auth.get()).getNextStartedActivity();
        assertNotNull(restored);
        assertEquals(redirect, restored.getData());
        assertEquals(AuthWebViewActivity.class.getName(), restored.getComponent().getClassName());
    }

    @Test public void externalShareDoesNotCreateModelAndPreservesStreamsAndGrantForUnlock() throws Exception {
        Context context = RuntimeEnvironment.getApplication();
        Uri one = Uri.parse("content://synthetic.example/one"), two = Uri.parse("content://synthetic.example/two");
        Intent share = new Intent(Intent.ACTION_SEND_MULTIPLE).setClass(context, ExternalShareActivity.class)
                .setType("image/png").putParcelableArrayListExtra(Intent.EXTRA_STREAM,
                        new ArrayList<>(Arrays.asList(one, two)))
                .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
        ActivityController<ExternalShareActivity> external = Robolectric.buildActivity(ExternalShareActivity.class, share).create();
        first = external;
        assertTrue(external.get().isFinishing());
        assertNull(field(ExternalShareActivity.class, external.get(), "model"));
        assertNull(field(ExternalShareActivity.class, external.get(), "sheet"));
        Intent prompt = shadowOf(external.get()).getNextStartedActivity();
        assertNotNull(prompt);
        assertEquals(PinActivity.class.getName(), prompt.getComponent().getClassName());
        assertNotNull(prompt.getClipData());
        assertEquals(2, prompt.getClipData().getItemCount());
        assertEquals(one, prompt.getClipData().getItemAt(0).getUri());
        assertEquals(two, prompt.getClipData().getItemAt(1).getUri());
        assertNotEquals(0, prompt.getFlags() & Intent.FLAG_GRANT_READ_URI_PERMISSION);
        assertTrue(PinGuard.unlock());
        PinGuard.resumePending(external.get(), prompt);
        Intent restored = shadowOf(external.get()).getNextStartedActivity();
        assertNotNull(restored);
        assertEquals(Intent.ACTION_SEND_MULTIPLE, restored.getAction());
        assertEquals(ExternalShareActivity.class.getName(), restored.getComponent().getClassName());
        assertEquals(2, restored.getClipData().getItemCount());
        assertNotEquals(0, restored.getFlags() & Intent.FLAG_GRANT_READ_URI_PERMISSION);
    }

    private static Object field(Class<?> owner, Object instance, String name) throws Exception {
        Field field = owner.getDeclaredField(name); field.setAccessible(true); return field.get(instance);
    }
}
