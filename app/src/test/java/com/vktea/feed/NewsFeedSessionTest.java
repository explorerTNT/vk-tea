package com.vktea.feed;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;
import static org.robolectric.Shadows.shadowOf;

import android.content.Context;
import android.os.Bundle;
import android.os.Looper;
import android.view.View;
import android.widget.FrameLayout;

import androidx.appcompat.app.AppCompatActivity;
import androidx.recyclerview.widget.RecyclerView;

import com.vktea.R;
import com.vktea.api.VKApi;
import com.vktea.auth.Session;
import com.vktea.msg.MessageLongPoll;

import org.json.JSONObject;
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
import org.robolectric.util.ReflectionHelpers;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.CountDownLatch;
import javax.crypto.SecretKey;
import javax.crypto.spec.SecretKeySpec;
import com.vktea.pin.PinGuard;

/** Only in-memory callbacks and synthetic account data are used. */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 28)
@LooperMode(LooperMode.Mode.PAUSED)
public class NewsFeedSessionTest {
    private Context context;
    private ActivityController<AppCompatActivity> host;
    private TestFeed fragment;

    @Before public void setUp() throws Exception {
        context = RuntimeEnvironment.getApplication();
        awaitCacheWrites();
        java.io.File[] old = context.getNoBackupFilesDir().listFiles((dir, name) -> name.startsWith("feed-v1-"));
        if (old != null) for (java.io.File file : old) file.delete();
        ReflectionHelpers.setStaticField(MessageLongPoll.class, "instance", null);
        Session.clear(context);
        Session.save(context, "synthetic-token-a", "42");
        host = Robolectric.buildActivity(AppCompatActivity.class);
        host.get().setTheme(R.style.Theme_VKTea);
        host.setup();
        FrameLayout container = new FrameLayout(host.get());
        container.setId(View.generateViewId());
        host.get().setContentView(container);
        fragment = new TestFeed();
        Bundle args = new Bundle();
        args.putLong("list_id", 0);
        fragment.setArguments(args);
        host.get().getSupportFragmentManager().beginTransaction().add(container.getId(), fragment).commitNow();
        shadowOf(Looper.getMainLooper()).idle();
    }

    @After public void tearDown() {
        if (host != null) host.close();
        try { awaitCacheWrites(); } catch (Exception e) { throw new AssertionError(e); }
        Session.clear(context);
        ReflectionHelpers.setStaticField(MessageLongPoll.class, "instance", null);
    }

    @Test public void sessionSwitchClearsVisibleFeedAndIgnoresLateCallbacks() throws Exception {
        VKApi.Callback pendingA = fragment.feedRequests.get(0);
        pendingA.success(feed("account-a"));
        assertEquals(1, rowCount());
        Session.save(context, "synthetic-token-b", "84");
        shadowOf(Looper.getMainLooper()).idle();
        assertEquals(0, rowCount());
        assertEquals(2, fragment.feedRequests.size());
        pendingA.success(feed("late-a"));
        pendingA.error(new VKApi.SessionChangedException());
        assertEquals(0, rowCount());
        fragment.feedRequests.get(1).error(new Exception("synthetic failure"));
        assertEquals(0, rowCount());
    }

    @Test public void cacheAppearsBeforeNetworkAndIsReplacedByLiveResponse() throws Exception {
        awaitCacheWrites();
        new FeedDiskCache(context, () -> TestFeed.KEY).write("42", Session.generation(), PinGuard.operationEpoch(),
                0, false, feed("cached"), System.currentTimeMillis());
        ReflectionHelpers.callInstanceMethod(fragment, "load");
        awaitCacheWrites();
        shadowOf(Looper.getMainLooper()).idle();
        assertEquals("cached", rowText());
        assertEquals(View.VISIBLE, fragment.requireView().findViewById(R.id.feed_cache_status).getVisibility());
        fragment.feedRequests.get(1).success(feed("live"));
        assertEquals("live", rowText());
        assertEquals(1, rowCount());
        assertEquals(View.GONE, fragment.requireView().findViewById(R.id.feed_cache_status).getVisibility());
    }

    @Test public void delayedCacheNeverReplacesFreshResponse() throws Exception {
        awaitCacheWrites();
        new FeedDiskCache(context, () -> TestFeed.KEY).write("42", Session.generation(), PinGuard.operationEpoch(),
                0, false, feed("cached"), System.currentTimeMillis());
        CountDownLatch started = new CountDownLatch(1), release = new CountDownLatch(1);
        FeedDiskCache.IO.execute(() -> {
            started.countDown();
            try { release.await(5, TimeUnit.SECONDS); }
            catch (InterruptedException interrupted) { Thread.currentThread().interrupt(); }
        });
        assertTrue(started.await(5, TimeUnit.SECONDS));
        try {
            ReflectionHelpers.callInstanceMethod(fragment, "load");
            fragment.feedRequests.get(1).success(feed("live"));
        } finally { release.countDown(); }
        awaitCacheWrites();
        shadowOf(Looper.getMainLooper()).idle();
        assertEquals("live", rowText());
        assertEquals(1, rowCount());
        assertEquals(View.GONE, fragment.requireView().findViewById(R.id.feed_cache_status).getVisibility());
    }

    @Test public void cacheShowsOfflineLabelOnFailure() throws Exception {
        awaitCacheWrites();
        new FeedDiskCache(context, () -> TestFeed.KEY).write("42", Session.generation(), PinGuard.operationEpoch(),
                0, false, feed("cached"), System.currentTimeMillis());
        ReflectionHelpers.callInstanceMethod(fragment, "load");
        fragment.feedRequests.get(1).error(new Exception("offline"));
        awaitCacheWrites();
        shadowOf(Looper.getMainLooper()).idle();
        assertEquals("cached", rowText());
        android.widget.TextView status = fragment.requireView().findViewById(R.id.feed_cache_status);
        assertEquals(context.getString(R.string.feed_saved_copy), status.getText().toString());
    }

    @Test public void pendingCachedResultCannotCrossAccountSwitch() throws Exception {
        awaitCacheWrites();
        new FeedDiskCache(context, () -> TestFeed.KEY).write("42", Session.generation(), PinGuard.operationEpoch(),
                0, false, feed("account-a"), System.currentTimeMillis());
        CountDownLatch started = new CountDownLatch(1), release = new CountDownLatch(1);
        FeedDiskCache.IO.execute(() -> {
            started.countDown();
            try { release.await(5, TimeUnit.SECONDS); }
            catch (InterruptedException interrupted) { Thread.currentThread().interrupt(); }
        });
        assertTrue(started.await(5, TimeUnit.SECONDS));
        try {
            ReflectionHelpers.callInstanceMethod(fragment, "load");
            Session.save(context, "synthetic-token-b", "84");
        } finally { release.countDown(); }
        awaitCacheWrites();
        shadowOf(Looper.getMainLooper()).idle();
        assertEquals(0, rowCount());
        assertEquals(View.GONE, fragment.requireView().findViewById(R.id.feed_cache_status).getVisibility());
    }

    private String rowText() {
        RecyclerView view = fragment.requireView().findViewById(R.id.feed_list);
        List<Post> posts = ReflectionHelpers.getField(view.getAdapter(), "posts");
        return posts.get(0).text;
    }

    private static void awaitCacheWrites() throws Exception {
        FeedDiskCache.IO.submit(() -> { }).get(5, TimeUnit.SECONDS);
    }

    @Test public void logoutClearsVisibleRowsWithoutNetworkAndStoppedScreenReloadsOnlyWhenStarted() throws Exception {
        VKApi.Callback pendingA = fragment.feedRequests.get(0);
        pendingA.success(feed("account-a"));
        assertEquals(1, rowCount());
        Session.clear(context);
        shadowOf(Looper.getMainLooper()).idle();
        assertEquals(0, rowCount());
        assertEquals(1, fragment.feedRequests.size());
        pendingA.success(feed("late-after-logout"));
        assertEquals(0, rowCount());

        host.pause().stop();
        Session.save(context, "synthetic-token-b", "84");
        shadowOf(Looper.getMainLooper()).idle();
        assertEquals(1, fragment.feedRequests.size());
        host.start().resume();
        shadowOf(Looper.getMainLooper()).idle();
        assertEquals(2, fragment.feedRequests.size());
        fragment.feedRequests.get(1).success(feed("account-b"));
        assertEquals(1, rowCount());
    }

    private int rowCount() {
        RecyclerView view = fragment.requireView().findViewById(R.id.feed_list);
        return view.getAdapter().getItemCount();
    }

    private static JSONObject feed(String text) throws Exception {
        return new JSONObject("{\"response\":{\"items\":[{\"source_id\":42,\"post_id\":1,"
                + "\"date\":1700000000,\"text\":\"" + text + "\"}],"
                + "\"profiles\":[{\"id\":42,\"first_name\":\"Synthetic\"}],\"groups\":[]}}");
    }

    public static final class TestFeed extends NewsFeedFragment {
        static final SecretKey KEY = new SecretKeySpec(new byte[32], "AES");
        final List<VKApi.Callback> feedRequests = new ArrayList<>();
        @Override protected FeedDiskCache createFeedCache(Context context) {
            return new FeedDiskCache(context, () -> KEY);
        }
        @Override protected void requestFeed(String params, VKApi.Callback callback) { feedRequests.add(callback); }
        @Override protected void requestStories(VKApi.Callback callback) { }
        @Override protected void fillIfShort() { }
    }
}
