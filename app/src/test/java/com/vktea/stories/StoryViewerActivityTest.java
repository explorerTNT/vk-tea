package com.vktea.stories;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;
import static org.robolectric.Shadows.shadowOf;

import android.content.Context;
import android.content.Intent;
import android.os.Looper;
import android.view.View;
import android.widget.TextView;

import androidx.annotation.Nullable;
import androidx.fragment.app.Fragment;
import androidx.media3.exoplayer.ExoPlayer;
import androidx.viewpager2.widget.ViewPager2;

import com.vktea.R;
import com.vktea.stories.StoryModels.Owner;
import com.vktea.stories.StoryModels.Story;
import com.vktea.stories.StoryModels.StoryFeed;

import org.junit.After;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.Robolectric;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.android.controller.ActivityController;
import org.robolectric.annotation.Config;
import org.robolectric.annotation.LooperMode;

import java.util.ArrayList;
import java.util.List;

/** Экран просмотрщика: открывается на нужном владельце, листается, отвечает и закрывается. */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 28)
@LooperMode(LooperMode.Mode.PAUSED)
public class StoryViewerActivityTest {
    /** Плеер и сеть заменены записью вызовов: экран проверяется без видео и VK. */
    public static class TestViewer extends StoryViewerActivity {
        final List<Long> seen = new ArrayList<>();
        Intent reply;
        long openedProfile;
        Long hidden;

        @Nullable @Override protected ExoPlayer createPlayer() { return null; }
        @Override public void markSeen(Story story) { seen.add(story.id); }
        @Override public void onReply(Owner owner, Story story) {
            reply = new Intent().putExtra("peer", owner.id).putExtra("draft", story.link() + "\n");
        }
        @Override public void openProfile(Owner owner) { openedProfile = owner.id; }
        @Override protected void hide(Owner owner) {
            hidden = owner.id;
            finish();
        }
    }

    private ActivityController<TestViewer> controller;

    @After public void close() {
        if (controller != null) controller.close();
    }

    private TestViewer open(long ownerId) throws Exception {
        StoryFeed feed = StoriesParser.parse(StorySamples.response());
        Context app = RuntimeEnvironment.application;
        StoryViewerActivity.open(app, feed, ownerId);
        // Экран берёт ленту из статического поля, поэтому достаточно повторить его запрос.
        Intent intent = new Intent(app, TestViewer.class).putExtra(StoryViewerActivity.EXTRA_OWNER_ID, ownerId);
        controller = Robolectric.buildActivity(TestViewer.class, intent).setup();
        idle();
        return controller.get();
    }

    private static void idle() {
        shadowOf(Looper.getMainLooper()).idle();
    }

    /** Страница, которая сейчас показана: ViewPager2 держит соседей в запущенном, но не возобновлённом виде. */
    private static StoryPageFragment page(StoryViewerActivity activity) {
        for (Fragment fragment : activity.getSupportFragmentManager().getFragments()) {
            if (fragment instanceof StoryPageFragment && fragment.isResumed() && fragment.getView() != null) {
                return (StoryPageFragment) fragment;
            }
        }
        throw new IllegalStateException("no page is shown");
    }

    private static <T extends View> T view(StoryViewerActivity activity, int id) {
        return page(activity).requireView().findViewById(id);
    }

    private static String name(StoryViewerActivity activity) {
        return ((TextView) view(activity, R.id.story_name)).getText().toString();
    }

    @Test public void itOpensOnTheTappedOwnerFromTheFirstUnseenStory() throws Exception {
        TestViewer viewer = open(7);
        assertEquals(0, viewer.session().ownerIndex());
        ViewPager2 pager = viewer.findViewById(R.id.story_pager);
        assertEquals(2, pager.getAdapter().getItemCount());
        assertEquals("Ann S", name(viewer));
        // Снимок 101 уже был просмотрен, поэтому начинается видео 102.
        assertEquals(Long.valueOf(102L), viewer.seen.get(0));
        assertEquals(1, viewer.seen.size());
    }

    @Test public void itOpensStraightOnTheSecondOwner() throws Exception {
        TestViewer viewer = open(-5);
        assertEquals(1, viewer.session().ownerIndex());
        assertEquals(1, ((ViewPager2) viewer.findViewById(R.id.story_pager)).getCurrentItem());
        assertEquals("Tea Club", name(viewer));
    }

    @Test public void theRightSideWalksThroughTheStoriesAndThenTheOwners() throws Exception {
        TestViewer viewer = open(7);
        view(viewer, R.id.story_next).performClick();
        idle();
        assertEquals(Long.valueOf(101L), viewer.seen.get(1));
        view(viewer, R.id.story_next).performClick();
        idle();
        ViewPager2 pager = viewer.findViewById(R.id.story_pager);
        assertEquals(1, viewer.session().ownerIndex());
        assertEquals(1, pager.getCurrentItem());
        assertEquals("Tea Club", name(viewer));
        // Последняя история последнего владельца закрывает просмотрщик.
        view(viewer, R.id.story_next).performClick();
        idle();
        assertTrue(viewer.isFinishing());
    }

    @Test public void theLeftSideStepsBack() throws Exception {
        TestViewer viewer = open(7);
        view(viewer, R.id.story_next).performClick();
        idle();
        assertEquals(1, viewer.session().storyIndex());
        view(viewer, R.id.story_prev).performClick();
        idle();
        assertEquals(0, viewer.session().storyIndex());
    }

    @Test public void aReplyCarriesTheLinkIntoTheChat() throws Exception {
        TestViewer viewer = open(7);
        view(viewer, R.id.story_reply).performClick();
        assertEquals(7L, viewer.reply.getLongExtra("peer", 0));
        assertEquals("https://vk.com/story7_102\n", viewer.reply.getStringExtra("draft"));
    }

    @Test public void theHeaderOpensTheOwnerAndTheCloseButtonFinishes() throws Exception {
        TestViewer viewer = open(7);
        view(viewer, R.id.story_header).performClick();
        assertEquals(7L, viewer.openedProfile);
        view(viewer, R.id.story_close).performClick();
        assertTrue(viewer.isFinishing());
    }

    @Test public void hidingTheOwnerClosesTheViewer() throws Exception {
        TestViewer viewer = open(-5);
        viewer.hide(viewer.session().owner());
        assertEquals(Long.valueOf(-5L), viewer.hidden);
        assertTrue(viewer.isFinishing());
    }
}
