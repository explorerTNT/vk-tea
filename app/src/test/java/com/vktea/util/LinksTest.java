package com.vktea.util;

import static org.junit.Assert.*;
import static org.robolectric.Shadows.shadowOf;

import android.app.Activity;
import android.content.ActivityNotFoundException;
import android.content.Context;
import android.content.Intent;
import android.net.Uri;

import com.vktea.MainActivity;
import com.vktea.auth.AuthWebViewActivity;
import com.vktea.feed.PostActivity;
import com.vktea.feed.VideoPlayerActivity;
import com.vktea.msg.ChatActivity;
import com.vktea.util.Links.Kind;
import com.vktea.util.Links.Target;

import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.Robolectric;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;

/** Ссылки из текстов не должны ронять приложение (issue #1) и должны открываться по смыслу. */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 28)
public class LinksTest {
    /** Простая активность-хост: смотрим, какие намерения она запускает. */
    public static class Host extends Activity {}

    @Test public void mentionsResolveToNativeObjects() {
        assertProfile("id123", 123);
        assertProfile("id123:bp456", 123);
        assertProfile("club456", -456);
        assertProfile("public7", -7);
        assertProfile("event9", -9);
        assertProfile("wall-1", -1);
        assertProfile("https://vk.com/id3", 3);
        assertProfile("https://m.vk.com/durov?w=club8", -8);
        // vk.ru - тот же ВКонтакте: его ссылки разбираются как объекты приложения, а не уходят в браузер.
        assertProfile("https://vk.ru/id3", 3);
        assertPost("https://vk.ru/wall-1_2", -1, 2, 0);

        assertPost("wall-1_2", -1, 2, 0);
        assertPost("wall-1_2?reply=5", -1, 2, 5);
        assertPost("https://m.vk.com/wall3_7?reply=9", 3, 7, 9);
        assertPost("https://vk.com/feed?w=wall-2_11", -2, 11, 0);

        assertVideo("video-1_2", -1, 2);
        assertVideo("https://vk.com/video123_456", 123, 456);

        assertChat("im?sel=123", 123);
        assertChat("https://vk.com/im?sel=c42", 2_000_000_042L);
        assertChat("write123", 123);
    }

    @Test public void pagesWithoutNativeScreenStayWeb() {
        Target shortName = Links.resolve("https://vk.com/durov");
        assertEquals(Kind.SHORT_NAME, shortName.kind);
        assertEquals("durov", shortName.name);

        assertVkPage("topic-1_2", "https://m.vk.com/topic-1_2");
        assertVkPage("photo-1_456", "https://m.vk.com/photo-1_456");
        String search = "https://vk.com/search?c[q]=%23tag&c[section]=statuses";
        Target tag = Links.resolve(search);
        assertEquals(Kind.HASHTAG, tag.kind);
        assertEquals("tag", tag.name);
        assertVkPage("https://vk.com/feed?section=groups", "https://vk.com/feed?section=groups");

        assertExternal("https://example.com/a?b=c", "https://example.com/a?b=c");
        assertExternal("https://example.com/a).", "https://example.com/a");
        assertExternal("https://en.wikipedia.org/wiki/A_(b)", "https://en.wikipedia.org/wiki/A_(b)");
        assertExternal("//example.com/x", "https://example.com/x");
        assertExternal("https://vk.com/away.php?to=https%3A%2F%2Fexample.com%2Fx", "https://example.com/x");
        // Адрес без схемы - внешний сайт, а не страница VK; свой домен разбирается как обычно.
        assertExternal("example.org/news/2026/x.html", "https://example.org/news/2026/x.html");
        Target ownPage = Links.resolve("vk.com/feed?section=groups");
        assertEquals(Kind.WEB, ownPage.kind);
        assertTrue(ownPage.vkPage);
        assertExternal("mailto:a@b.c", "mailto:a@b.c");

        assertNull(Links.resolve(null));
        assertNull(Links.resolve(""));
        assertNull(Links.resolve("   "));
    }

    @Test public void opensVkObjectsNatively() {
        Activity activity = activity();

        assertTrue(Links.open(activity, "id123"));
        Intent profile = shadowOf(activity).getNextStartedActivity();
        assertEquals(MainActivity.class.getName(), profile.getComponent().getClassName());
        assertEquals(123L, profile.getLongExtra(MainActivity.EXTRA_OPEN_PROFILE, 0));

        Links.open(activity, "wall-1_2?reply=5");
        Intent post = shadowOf(activity).getNextStartedActivity();
        assertEquals(PostActivity.class.getName(), post.getComponent().getClassName());
        assertEquals(-1L, post.getLongExtra("owner_id", 0));
        assertEquals(2L, post.getLongExtra("post_id", 0));
        assertEquals(5L, post.getLongExtra("target_comment_id", 0));

        Links.open(activity, "video-1_2");
        Intent video = shadowOf(activity).getNextStartedActivity();
        assertEquals(VideoPlayerActivity.class.getName(), video.getComponent().getClassName());
        assertEquals(-1L, video.getLongExtra("owner_id", 0));
        assertEquals(2L, video.getLongExtra("video_id", 0));
        assertNull(shadowOf(activity).getNextStartedActivity());

        Links.open(activity, "im?sel=c42");
        Intent chat = shadowOf(activity).getNextStartedActivity();
        assertEquals(ChatActivity.class.getName(), chat.getComponent().getClassName());
        assertEquals(2_000_000_042L, chat.getLongExtra(ChatActivity.EXTRA_PEER_ID, 0));

        // Хэштег остаётся в приложении: открывается лента записей по тегу.
        Links.open(activity, "https://vk.com/search?c[q]=%23tea&c[section]=statuses");
        Intent tag = shadowOf(activity).getNextStartedActivity();
        assertEquals(com.vktea.feed.TagFeedActivity.class.getName(), tag.getComponent().getClassName());
        assertEquals("tea", tag.getStringExtra(com.vktea.feed.TagFeedActivity.EXTRA_TAG));
    }

    @Test public void externalLinksGoToTheBrowser() {
        Activity activity = activity();
        Uri[] opened = new Uri[1];
        Links.Browser real = replaceBrowser((context, uri) -> opened[0] = uri);
        try {
            assertTrue(Links.open(activity, "https://example.com/page"));
            assertEquals("https://example.com/page", opened[0].toString());
            assertNull(shadowOf(activity).getNextStartedActivity());
        } finally {
            Links.browser = real;
        }
    }

    @Test public void vkPagesOpenInApp() {
        Activity activity = activity();

        assertTrue(Links.open(activity, "topic-1_2"));
        Intent web = shadowOf(activity).getNextStartedActivity();
        assertEquals(AuthWebViewActivity.class.getName(), web.getComponent().getClassName());
        assertEquals("https://m.vk.com/topic-1_2", web.getDataString());
    }

    @Test public void fallsBackToInAppWhenNoBrowserHandlesTheLink() {
        Activity activity = activity();
        Links.Browser real = replaceBrowser((context, uri) -> {
            throw new ActivityNotFoundException("no browser");
        });
        try {
            assertTrue(Links.open(activity, "https://example.com/page"));
            Intent web = shadowOf(activity).getNextStartedActivity();
            assertEquals(AuthWebViewActivity.class.getName(), web.getComponent().getClassName());
            assertEquals("https://example.com/page", web.getDataString());

            assertTrue(Links.open(activity, "mailto:a@b.c"));
            assertEquals(AuthWebViewActivity.class.getName(),
                    shadowOf(activity).getNextStartedActivity().getComponent().getClassName());
        } finally {
            Links.browser = real;
        }
    }

    private static Links.Browser replaceBrowser(Links.Browser browser) {
        Links.Browser real = Links.browser;
        Links.browser = browser;
        return real;
    }

    private static Activity activity() {
        return Robolectric.buildActivity(Host.class).setup().get();
    }

    private static void assertProfile(String link, long ownerId) {
        Target target = Links.resolve(link);
        assertEquals(Kind.PROFILE, target.kind);
        assertEquals(ownerId, target.ownerId);
    }

    private static void assertPost(String link, long ownerId, long postId, long commentId) {
        Target target = Links.resolve(link);
        assertEquals(Kind.POST, target.kind);
        assertEquals(ownerId, target.ownerId);
        assertEquals(postId, target.itemId);
        assertEquals(commentId, target.commentId);
    }

    private static void assertVideo(String link, long ownerId, long videoId) {
        Target target = Links.resolve(link);
        assertEquals(Kind.VIDEO, target.kind);
        assertEquals(ownerId, target.ownerId);
        assertEquals(videoId, target.itemId);
    }

    private static void assertChat(String link, long peerId) {
        Target target = Links.resolve(link);
        assertEquals(Kind.CHAT, target.kind);
        assertEquals(peerId, target.ownerId);
    }

    private static void assertVkPage(String link, String url) {
        Target target = Links.resolve(link);
        assertEquals(Kind.WEB, target.kind);
        assertTrue(target.vkPage);
        assertEquals(url, target.url);
    }

    private static void assertExternal(String link, String url) {
        Target target = Links.resolve(link);
        assertEquals(Kind.WEB, target.kind);
        assertFalse(target.vkPage);
        assertEquals(url, target.url);
    }
}
