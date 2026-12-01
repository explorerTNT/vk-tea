package com.vktea.feed;

import static org.junit.Assert.*;
import static org.robolectric.Shadows.shadowOf;

import android.content.Context;
import android.net.Uri;
import android.os.Looper;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import org.json.JSONObject;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.annotation.Config;
import org.robolectric.annotation.LooperMode;

/** Fake responses only; no VK account, network, or content provider is accessed. */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 28)
@LooperMode(LooperMode.Mode.PAUSED)
public class WallPostPublisherPinTest {
    @Test public void lockAndUnlockAfterUploadServerCannotContinueOldOperation() throws Exception {
        AtomicInteger epoch = new AtomicInteger();
        List<String> methods = Collections.synchronizedList(new ArrayList<>());
        Context context = RuntimeEnvironment.getApplication();
        WallPostPublisher publisher = new WallPostPublisher(context, () -> epoch.get() == 0, (method, params) -> {
            methods.add(method); epoch.incrementAndGet();
            return new JSONObject().put("response", new JSONObject().put("upload_url", "https://example.invalid/upload"));
        });
        AtomicReference<String> result = new AtomicReference<>();
        publisher.publish("synthetic", Collections.singletonList(Uri.parse("content://invalid/photo")), callback(result));
        await(result);
        assertEquals(Collections.singletonList("photos.getWallUploadServer"), methods);
        assertTrue(result.get().startsWith("error:"));
    }
    @Test public void submittedWallPostAfterLockIsReportedUnconfirmedNotSuccess() throws Exception {
        AtomicInteger epoch = new AtomicInteger();
        List<String> methods = Collections.synchronizedList(new ArrayList<>());
        WallPostPublisher publisher = new WallPostPublisher(RuntimeEnvironment.getApplication(), () -> epoch.get() == 0, (method, params) -> {
            methods.add(method); epoch.incrementAndGet();
            return new JSONObject().put("response", new JSONObject().put("post_id", 42));
        });
        AtomicReference<String> result = new AtomicReference<>();
        publisher.publish("synthetic", Collections.emptyList(), callback(result)); await(result);
        assertEquals(Collections.singletonList("wall.post"), methods);
        assertTrue(result.get().contains("Не удалось подтвердить"));
    }
    @Test public void activeTextPostReportsSuccess() throws Exception {
        WallPostPublisher publisher = new WallPostPublisher(RuntimeEnvironment.getApplication(), () -> true,
                (method, params) -> new JSONObject().put("response", new JSONObject().put("post_id", 42)));
        AtomicReference<String> result = new AtomicReference<>();
        publisher.publish("synthetic", Collections.emptyList(), callback(result)); await(result);
        assertEquals("success:42", result.get());
    }
    private static WallPostPublisher.Callback callback(AtomicReference<String> result) {
        return new WallPostPublisher.Callback() {
            @Override public void onPublished(long id) { result.set("success:" + id); }
            @Override public void onError(String message) { result.set("error:" + message); }
        };
    }
    private static void await(AtomicReference<String> result) throws Exception {
        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(4);
        while (result.get() == null && System.nanoTime() < deadline) {
            shadowOf(Looper.getMainLooper()).idle(); Thread.sleep(2);
        }
        assertNotNull("Publisher did not finish", result.get());
    }
}
