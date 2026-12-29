package com.vktea.feed;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import android.content.Context;
import android.content.SharedPreferences;

import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.annotation.Config;

import java.util.Collections;

@RunWith(RobolectricTestRunner.class)
@Config(sdk = 28)
public class FeedSeenTest {
    private SharedPreferences prefs;

    @Before public void setUp() {
        prefs = RuntimeEnvironment.getApplication().getSharedPreferences("feed_seen_test", Context.MODE_PRIVATE);
        prefs.edit().clear().commit();
    }

    @Test public void shownPostsAreRememberedAcrossScreens() {
        new FeedSeen(prefs, "seen_42").mark("7_1");
        FeedSeen reopened = new FeedSeen(prefs, "seen_42");
        assertTrue(reopened.contains("7_1"));
        assertFalse(reopened.contains("7_2"));
        assertFalse(new FeedSeen(prefs, "seen_84").contains("7_1"));
    }

    @Test public void oldestPostsGiveWayWhenTheLimitIsReached() {
        FeedSeen seen = new FeedSeen(prefs, "seen_42");
        for (int i = 0; i < 600; i++) seen.mark("9_" + i);
        seen.mark("9_600");
        assertEquals(600, seen.size());
        assertFalse(seen.contains("9_0"));
        assertTrue(seen.contains("9_1"));
        assertTrue(seen.contains("9_600"));
    }

    @Test public void showingAPostAgainKeepsIt() {
        FeedSeen seen = new FeedSeen(prefs, "seen_42");
        for (int i = 0; i < 600; i++) seen.mark("9_" + i);
        seen.mark("9_0");
        seen.mark("9_600");
        assertTrue(seen.contains("9_0"));
        assertFalse(seen.contains("9_1"));
    }

    @Test public void nothingIsStoredForAnUnknownIdentifier() {
        FeedSeen seen = new FeedSeen(prefs, "seen_42");
        seen.mark(null);
        assertFalse(seen.contains(null));
        assertEquals(0, seen.size());
        assertNull(FeedSeen.id(new Post(9, "", "", "", 1, Collections.emptyList(), 1, 0, 0, 0,
                false, Post.TYPE_POST, 9, 0)));
        assertNull(FeedSeen.id(null));
        assertEquals("-9_5", FeedSeen.id(new Post(9, "", "", "", 1, Collections.emptyList(), 1, 0, 0, 0,
                false, Post.TYPE_POST, -9, 5)));
    }
}
