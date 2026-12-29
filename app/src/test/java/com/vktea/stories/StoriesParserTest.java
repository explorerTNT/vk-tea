package com.vktea.stories;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import com.vktea.stories.StoryModels.Owner;
import com.vktea.stories.StoryModels.Story;
import com.vktea.stories.StoryModels.StoryFeed;

import org.json.JSONObject;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;

/** Ответ stories.get превращается в владельцев с историями независимо от формы, которую выбрал VK. */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 28)
public class StoriesParserTest {
    @Test public void ownersArriveFromBothResponseShapes() throws Exception {
        StoryFeed feed = StoriesParser.parse(StorySamples.response());
        assertEquals(2, feed.owners.size());
        Owner ann = feed.owners.get(0);
        assertEquals(7L, ann.id);
        assertEquals("Ann S", ann.name);
        assertEquals("https://pp7.userapi.com/a7.png", ann.photo);
        assertFalse(ann.group());
        assertEquals(2, ann.stories.size());
        // Внутри владельца истории идут по времени: сначала видео, потом снимок.
        assertEquals(102L, ann.stories.get(0).id);
        assertEquals(101L, ann.stories.get(1).id);
        Owner club = feed.owners.get(1);
        assertEquals(-5L, club.id);
        assertEquals("Tea Club", club.name);
        assertTrue(club.group());
    }

    @Test public void theLargestMediaIsChosen() throws Exception {
        Owner ann = StoriesParser.parse(StorySamples.response()).owners.get(0);
        Story video = ann.stories.get(0);
        assertTrue(video.isVideo());
        assertEquals("https://vk.com/720.mp4", video.videoUrl);
        assertEquals("https://vk.com/f800.jpg", video.firstFrame);
        assertEquals(12_500L, video.durationMs);
        assertEquals("key102", video.accessKey);
        assertFalse(video.seen);
        assertEquals("https://vk.com/story7_102", video.link());
        Story photo = ann.stories.get(1);
        assertFalse(photo.isVideo());
        assertEquals("https://sun1-2.userapi.com/y.jpg", photo.photoUrl);
        // Крошечная копия не годится как подложка: берётся первая не уже 320 пикселей.
        assertEquals("https://sun1-2.userapi.com/y.jpg", photo.previewUrl);
        assertTrue(photo.seen);
        assertNull(photo.accessKey);
    }

    @Test public void deletedStoriesAreSkippedAndExpiredOnesStay() throws Exception {
        Owner club = StoriesParser.parse(StorySamples.response()).owners.get(1);
        assertEquals(1, club.stories.size());
        assertEquals(201L, club.stories.get(0).id);
        assertTrue(club.stories.get(0).expired);
    }

    @Test public void theFeedFindsOwnersAndToleratesEmptyAnswers() throws Exception {
        StoryFeed feed = StoriesParser.parse(StorySamples.response());
        assertEquals(1, feed.indexOf(-5));
        assertEquals(0, feed.indexOf(999));
        assertFalse(feed.isEmpty());
        assertTrue(StoriesParser.parse(new JSONObject("{\"response\":{\"items\":[]}}")).isEmpty());
        assertTrue(StoriesParser.parse(new JSONObject("{}")).isEmpty());
        assertTrue(StoriesParser.parse(null).isEmpty());
    }
}
