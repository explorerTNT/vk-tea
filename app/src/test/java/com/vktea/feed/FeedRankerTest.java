package com.vktea.feed;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;

public class FeedRankerTest {
    private static final long HOUR = 60 * 60;
    private static final long NOW = 1_800_000_000L;

    @Test public void reactionsWinWithOlderPostsLosingWeight() {
        List<Post> posts = Arrays.asList(
                post(1, 5, 0, 0, NOW - HOUR),
                post(2, 500, 0, 0, NOW - 30 * HOUR),
                post(3, 50, 0, 0, NOW - 60 * HOUR));
        assertArrayEquals(new int[] {1, 2, 0}, FeedRanker.order(posts, NOW, id -> false));
    }

    @Test public void weightHalvesEveryTwoDays() {
        Post post = post(1, 100, 0, 0, NOW);
        assertEquals(100.0, FeedRanker.score(post, NOW, false), 1e-9);
        assertEquals(50.0, FeedRanker.score(post, NOW + 48 * HOUR, false), 1e-9);
        assertEquals(25.0, FeedRanker.score(post, NOW + 96 * HOUR, false), 1e-9);
    }

    @Test public void commentsAndRepostsCountAsReactions() {
        assertEquals(6.0, FeedRanker.score(post(1, 1, 2, 3, NOW), NOW, false), 1e-9);
    }

    @Test public void aShownPostRanksBelowAFreshOneOfSimilarReach() {
        Post shown = post(1, 500, 0, 0, NOW - 30 * HOUR);
        Post fresh = post(2, 300, 0, 0, NOW - 10 * HOUR);
        List<Post> posts = Arrays.asList(shown, fresh);
        assertArrayEquals(new int[] {0, 1}, FeedRanker.order(posts, NOW, id -> false));
        assertArrayEquals(new int[] {1, 0}, FeedRanker.order(posts, NOW, id -> id.equals("9_1")));
    }

    @Test public void equalPopularityPrefersTheNewerPost() {
        List<Post> posts = Arrays.asList(post(1, 20, 0, 0, NOW - 48 * HOUR), post(2, 10, 0, 0, NOW));
        assertArrayEquals(new int[] {1, 0}, FeedRanker.order(posts, NOW, id -> false));
    }

    @Test public void aPostWithoutAnIdentifierNeverCountsAsShown() {
        Post anonymous = new Post(9, "", "", "", NOW, Collections.emptyList(), 10, 0, 0, 0,
                false, Post.TYPE_POST, 9, 0);
        AtomicInteger asked = new AtomicInteger();
        List<Post> posts = new ArrayList<>(Collections.singletonList(anonymous));
        assertArrayEquals(new int[] {0}, FeedRanker.order(posts, NOW, id -> asked.incrementAndGet() >= 0));
        assertEquals(0, asked.get());
    }

    @Test public void emptyListGivesEmptyOrder() {
        assertEquals(0, FeedRanker.order(Collections.emptyList(), NOW, id -> true).length);
    }

    private static Post post(long id, int likes, int comments, int reposts, long date) {
        return new Post(9, "", "", "post " + id, date, Collections.emptyList(), likes, comments, reposts, 0,
                false, Post.TYPE_POST, 9, id);
    }
}
