package com.vktea.stories;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import com.vktea.stories.StoryModels.Owner;
import com.vktea.stories.StoryModels.Story;
import com.vktea.stories.StoryModels.StoryFeed;

import org.junit.Test;

import java.util.ArrayList;
import java.util.Arrays;

/** Ход просмотра: с чего начать, куда идти дальше и когда закончить. */
public class StorySessionTest {
    private static Story story(long id, boolean seen) {
        return new Story(id, id / 100, StoryModels.PHOTO, id, seen, false, null,
                "https://example.test/" + id + ".jpg", null, null, null, 0);
    }

    private static Owner owner(long id, Story... stories) {
        return new Owner(id, "Owner " + id, "", id < 0, Arrays.asList(stories));
    }

    private final Owner ann = owner(7, story(101, true), story(102, false), story(103, false));
    private final Owner club = owner(-5, story(201, false));
    private final Owner bob = owner(9, story(301, true));
    private final StoryFeed feed = new StoryFeed(new ArrayList<>(Arrays.asList(ann, club, bob)));

    @Test public void viewingStartsAtTheFirstUnseenStory() {
        StorySession session = new StorySession(feed, 7);
        assertEquals(0, session.ownerIndex());
        assertEquals(1, session.storyIndex());
        assertEquals(102L, session.story().id);
        assertTrue(ann.viewed());
        assertFalse(club.viewed());
    }

    @Test public void aFullySeenOwnerStartsFromItsFirstStory() {
        StorySession session = new StorySession(feed, 9);
        assertEquals(2, session.ownerIndex());
        assertEquals(0, session.storyIndex());
        assertEquals(301L, session.story().id);
    }

    @Test public void nextWalksThroughTheStoriesAndThenTheOwners() {
        StorySession session = new StorySession(feed, 7);
        assertTrue(session.next());
        assertEquals(103L, session.story().id);
        assertTrue(session.next());
        assertEquals(1, session.ownerIndex());
        assertEquals(201L, session.story().id);
        assertTrue(club.viewed());
        assertTrue(session.next());
        assertEquals(2, session.ownerIndex());
        assertEquals(301L, session.story().id);
        assertFalse(session.next());
        assertTrue(session.finished());
        assertNull(session.story());
        assertFalse(session.hasNext());
        assertFalse(session.next());
    }

    @Test public void previousStepsBackThroughOwners() {
        StorySession session = new StorySession(feed, 7);
        session.next();
        session.next();
        session.next();
        assertTrue(session.hasPrevious());
        assertTrue(session.previous());
        assertEquals(1, session.ownerIndex());
        assertEquals(0, session.storyIndex());
        assertTrue(session.previous());
        assertEquals(0, session.ownerIndex());
        assertEquals(0, session.storyIndex());
        assertFalse(session.previous());
        assertFalse(session.hasPrevious());
    }

    @Test public void showingAnotherOwnerRevivesAFinishedSession() {
        StorySession session = new StorySession(feed, 7);
        session.next();
        session.next();
        session.next();
        assertFalse(session.next());
        session.showOwner(0);
        assertFalse(session.finished());
        assertEquals(0, session.ownerIndex());
        assertEquals(102L, session.story().id);
        session.showOwner(99);
        assertEquals(0, session.ownerIndex());
    }

    @Test public void anUnknownOwnerFallsBackToTheStart() {
        StorySession session = new StorySession(feed, 12345);
        assertEquals(0, session.ownerIndex());
        assertEquals(102L, session.story().id);
    }
}
