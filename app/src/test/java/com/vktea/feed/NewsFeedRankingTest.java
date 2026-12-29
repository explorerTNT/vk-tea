package com.vktea.feed;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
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
import com.vktea.pin.PinGuard;

import org.json.JSONArray;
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
import java.util.Arrays;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.concurrent.TimeUnit;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import javax.crypto.SecretKey;
import javax.crypto.spec.SecretKeySpec;

/** Порядок ленты: сначала популярные записи за последние дни, дальше обычная лента. */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 28)
@LooperMode(LooperMode.Mode.PAUSED)
public class NewsFeedRankingTest {
    private Context context;
    private ActivityController<AppCompatActivity> host;
    private RankingFeed fragment;
    private int containerId;

    @Before public void setUp() throws Exception {
        context = RuntimeEnvironment.getApplication();
        awaitCacheWrites();
        Session.clear(context);
        Session.save(context, "synthetic-token", "42");
        host = Robolectric.buildActivity(AppCompatActivity.class);
        host.get().setTheme(R.style.Theme_VKTea);
        host.setup();
        FrameLayout container = new FrameLayout(host.get());
        container.setId(View.generateViewId());
        containerId = container.getId();
        host.get().setContentView(container);
        fragment = new RankingFeed();
        fragment.setArguments(new Bundle());
        host.get().getSupportFragmentManager().beginTransaction().add(container.getId(), fragment).commitNow();
        shadowOf(Looper.getMainLooper()).idle();
    }

    @After public void tearDown() {
        if (host != null) host.close();
        try { awaitCacheWrites(); } catch (Exception e) { throw new AssertionError(e); }
        Session.clear(context);
    }

    @Test public void theFirstScreenAsksForThePopularWindow() {
        assertEquals(1, fragment.queries.size());
        String query = fragment.queries.get(0);
        assertTrue(query, query.contains("count=" + FeedRanker.BLOCK_SIZE));
        Matcher start = Pattern.compile("start_time=(\\d+)").matcher(query);
        Matcher end = Pattern.compile("end_time=(\\d+)").matcher(query);
        assertTrue(query, start.find());
        assertTrue(query, end.find());
        assertEquals(FeedRanker.WINDOW_SECONDS, Long.parseLong(end.group(1)) - Long.parseLong(start.group(1)));
        assertFalse(query, query.contains("start_from"));
    }

    /** Хэштег из текста записи открывается своей лентой: тот же список записей, но из newsfeed.search. */
    @Test public void aHashtagReadsNewsfeedSearchWithoutStoriesOrCache() throws Exception {
        host.get().getSupportFragmentManager().beginTransaction().remove(fragment).commitNow();
        TagFeed tag = new TagFeed();
        tag.setArguments(NewsFeedFragment.forTag("чай").getArguments());
        host.get().getSupportFragmentManager().beginTransaction().add(containerId, tag).commitNow();
        shadowOf(Looper.getMainLooper()).idle();
        assertEquals(1, tag.calls.size());
        String query = tag.calls.get(0);
        assertTrue(query, query.startsWith("newsfeed.search "));
        assertTrue(query, query.contains("&q=" + android.net.Uri.encode("чай")));
        assertTrue(query, query.contains("extended=1"));
    }

    @Test public void theMostReactedPostsComeFirstAndSeenOnesSink() throws Exception {
        long now = System.currentTimeMillis() / 1000;
        fragment.seen.marked.add("42_3");
        answer(0, feed(post(2, "B", now - 3600, 50), post(1, "A", now - 600, 10), post(3, "C", now - 7200, 30)));
        assertEquals(Arrays.asList("B", "A", "C"), texts());
        assertEquals(1, fragment.fills);
        // Показанные записи запоминаются, чтобы в следующий раз уступить место свежим.
        layout();
        assertTrue(fragment.seen.marked.contains("42_2"));
    }

    @Test public void olderPostsFollowInFeedOrderWithoutRepeats() throws Exception {
        long now = System.currentTimeMillis() / 1000;
        answer(0, feed(post(1, "A", now - 600, 10)));
        fragment.fillNow();
        shadowOf(Looper.getMainLooper()).idle();
        assertEquals(2, fragment.queries.size());
        String tail = fragment.queries.get(1);
        assertTrue(tail, tail.contains("count=20"));
        assertTrue(tail, tail.contains("&end_time="));
        assertFalse(tail, tail.contains("start_time"));
        assertFalse(tail, tail.contains("start_from"));
        // Попавшие в окно и уже показанные записи второй раз не приходят.
        answer(1, feed("cursor", post(4, "X", now - 4 * 24 * 3600, 0), post(1, "A", now - 4 * 24 * 3600, 0),
                post(5, "W", now - 60, 99)));
        assertEquals(Arrays.asList("A", "X"), texts());
        assertEquals(2, fragment.fills);
        fragment.fillNow();
        shadowOf(Looper.getMainLooper()).idle();
        assertEquals(3, fragment.queries.size());
        assertTrue(fragment.queries.get(2), fragment.queries.get(2).contains("start_from=cursor"));
        assertTrue(fragment.queries.get(2), fragment.queries.get(2).contains("&end_time="));
        // Две пустые страницы подряд означают, что более старых записей нет.
        answer(2, feed("next"));
        fragment.fillNow();
        shadowOf(Looper.getMainLooper()).idle();
        assertEquals(4, fragment.queries.size());
        answer(3, feed("next2"));
        fragment.fillNow();
        shadowOf(Looper.getMainLooper()).idle();
        assertEquals(4, fragment.queries.size());
        assertEquals(Arrays.asList("A", "X"), texts());
    }

    @Test public void aSavedCopyKeepsTheOrderItWasShownIn() throws Exception {
        awaitCacheWrites();
        JSONObject saved = feed(post(7, "Y", 1, 0), post(8, "Z", 2, 0));
        saved.getJSONObject("response").put("_tea_window_start", 1);
        new FeedDiskCache(context, () -> RankingFeed.KEY).write("42", Session.generation(), PinGuard.operationEpoch(),
                0, false, saved, System.currentTimeMillis());
        ReflectionHelpers.callInstanceMethod(fragment, "load");
        awaitCacheWrites();
        shadowOf(Looper.getMainLooper()).idle();
        assertEquals(Arrays.asList("Y", "Z"), texts());
        // Пока показана копия, прокрутка ничего не просит; живой блок заменяет её.
        fragment.fillNow();
        shadowOf(Looper.getMainLooper()).idle();
        assertEquals(2, fragment.queries.size());
        answer(1, feed(post(9, "L", System.currentTimeMillis() / 1000, 5)));
        assertEquals(Collections.singletonList("L"), texts());
    }

    @Test public void sortingByDateKeepsThePlainFeed() throws Exception {
        fragment.setSortRecent(true);
        String plain = fragment.queries.get(fragment.queries.size() - 1);
        assertTrue(plain, plain.contains("count=20"));
        assertFalse(plain, plain.contains("start_time"));
        assertFalse(plain, plain.contains("end_time"));
        long now = System.currentTimeMillis() / 1000;
        answer(fragment.queries.size() - 1, feed(post(1, "old", now - 500, 1), post(2, "new", now - 10, 0)));
        assertEquals(Arrays.asList("new", "old"), texts());
    }

    @Test public void aFailedBlockFallsBackToThePlainFeedUntilTheNextRefresh() throws Exception {
        fragment.callbacks.get(0).error(new Exception("refused"));
        assertEquals(2, fragment.queries.size());
        String plain = fragment.queries.get(1);
        assertTrue(plain, plain.contains("count=20"));
        assertFalse(plain, plain.contains("start_time"));
        assertFalse(plain, plain.contains("end_time"));
        long now = System.currentTimeMillis() / 1000;
        answer(1, feed(post(1, "A", now, 1), post(2, "B", now - 5, 50)));
        assertEquals(Arrays.asList("A", "B"), texts());
        // Обновление снова пробует популярный блок.
        fragment.setSortRecent(false);
        String again = fragment.queries.get(fragment.queries.size() - 1);
        assertTrue(again, again.contains("start_time="));
    }

    private void answer(int index, JSONObject response) {
        fragment.callbacks.get(index).success(response);
        shadowOf(Looper.getMainLooper()).idle();
    }

    @SuppressWarnings("unchecked")
    private List<String> texts() {
        RecyclerView list = fragment.requireView().findViewById(R.id.feed_list);
        List<Post> posts = ReflectionHelpers.getField(list.getAdapter(), "posts");
        List<String> texts = new ArrayList<>();
        for (Post post : posts) texts.add(post.text);
        return texts;
    }

    private void layout() {
        View view = fragment.requireView();
        int width = View.MeasureSpec.makeMeasureSpec(1080, View.MeasureSpec.EXACTLY);
        int height = View.MeasureSpec.makeMeasureSpec(2340, View.MeasureSpec.EXACTLY);
        view.measure(width, height);
        view.layout(0, 0, 1080, 2340);
        shadowOf(Looper.getMainLooper()).idle();
    }

    private static void awaitCacheWrites() throws Exception {
        FeedDiskCache.IO.submit(() -> { }).get(5, TimeUnit.SECONDS);
    }

    private static JSONObject feed(JSONObject... items) throws Exception {
        return feed("", items);
    }

    private static JSONObject feed(String cursor, JSONObject... items) throws Exception {
        JSONArray array = new JSONArray();
        for (JSONObject item : items) array.put(item);
        return new JSONObject().put("response", new JSONObject().put("items", array).put("next_from", cursor)
                .put("profiles", new JSONArray().put(new JSONObject().put("id", 42).put("first_name", "Synthetic")))
                .put("groups", new JSONArray()));
    }

    private static JSONObject post(long id, String text, long date, int likes) throws Exception {
        return new JSONObject().put("source_id", 42).put("post_id", id).put("date", date).put("text", text)
                .put("likes", new JSONObject().put("count", likes))
                .put("comments", new JSONObject().put("count", 0))
                .put("reposts", new JSONObject().put("count", 0));
    }

    /** Лента по хэштегу: запросы записываются вместе с методом, ответов нет. */
    public static final class TagFeed extends NewsFeedFragment {
        final List<String> calls = new ArrayList<>();
        @Override protected void requestFeed(String params, VKApi.Callback callback) {
            calls.add(feedMethod() + " " + params);
        }
        @Override protected void requestStories(VKApi.Callback callback) { calls.add("stories.get"); }
    }

    public static final class RankingFeed extends NewsFeedFragment {
        static final SecretKey KEY = new SecretKeySpec(new byte[32], "AES");
        final List<String> queries = new ArrayList<>();
        final List<VKApi.Callback> callbacks = new ArrayList<>();
        final RecordingSeen seen = new RecordingSeen();
        int fills;
        @Override protected FeedDiskCache createFeedCache(Context context) {
            return new FeedDiskCache(context, () -> KEY);
        }
        @Override protected void requestFeed(String params, VKApi.Callback callback) {
            queries.add(params);
            callbacks.add(callback);
        }
        @Override protected void requestStories(VKApi.Callback callback) { }
        @Override protected FeedRanker.Seen createSeen() { return seen; }
        @Override protected void fillIfShort() { fills++; }
        /** Запускает настоящую проверку конца списка, которую экран сам делает после блока. */
        void fillNow() { super.fillIfShort(); }
    }

    static final class RecordingSeen implements FeedRanker.Seen {
        final Set<String> marked = new HashSet<>();
        @Override public boolean seen(String id) { return marked.contains(id); }
        @Override public void mark(String id) { marked.add(id); }
    }
}
