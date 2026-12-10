package com.vktea.notifications;

import static org.junit.Assert.*;

import org.junit.Test;

/** Link recognition never lets a remote notification choose an external application. */
public class NotificationTargetTest {
    @Test public void decodesVkPathsAndSelectedObjectsInQueries() {
        NotificationTarget post = NotificationTarget.parse("https://m.vk.com/wall-7_42");
        assertEquals(NotificationTarget.Kind.POST, post.kind);
        assertEquals(-7, post.ownerId); assertEquals(42, post.itemId);
        post = NotificationTarget.parse("https://vk.com/feed?w=wall-7_42%2Fall");
        assertEquals(NotificationTarget.Kind.POST, post.kind); assertEquals(42, post.itemId);
        NotificationTarget photo = NotificationTarget.parse("https://vk.com/feed?z=photo-7_5_abc%2Fwall-7_42");
        assertEquals(NotificationTarget.Kind.PHOTO, photo.kind);
        assertEquals(-7, photo.ownerId); assertEquals(5, photo.itemId); assertEquals("abc", photo.accessKey);
        NotificationTarget video = NotificationTarget.parse("https://www.vk.ru/video-9_42_token");
        assertEquals(NotificationTarget.Kind.VIDEO, video.kind); assertEquals("token", video.accessKey);
        assertEquals(-33, NotificationTarget.parse("https://vk.com/public33").ownerId);
        assertEquals(33, NotificationTarget.parse("https://vk.com/id33").ownerId);
    }

    @Test public void rejectsForeignHostsCredentialsAndNonstandardPorts() {
        for (String value : new String[]{"http://vk.com/wall1_2", "https://evilvk.com/wall1_2",
                "https://vk.com.evil.invalid/wall1_2", "https://vk.com@evil.invalid/wall1_2",
                "https://user:pass@vk.com/wall1_2", "https://vk.com:444/wall1_2", "file:///private"})
            assertNull(value, NotificationTarget.parse(value));
    }

    @Test public void unknownOrMalformedObjectsDoNotInventNativeIds() {
        assertEquals(NotificationTarget.Kind.WEB, NotificationTarget.parse("https://vk.com/topic1_2").kind);
        assertEquals(NotificationTarget.Kind.WEB, NotificationTarget.parse("https://vk.com/wall0_1").kind);
        assertEquals(NotificationTarget.Kind.WEB, NotificationTarget.parse("https://vk.com/wall999999999999999999999_1").kind);
        assertEquals(NotificationTarget.Kind.WEB, NotificationTarget.parse("https://vk.com/page?text=wall1_2").kind);
    }

    @Test public void wallReplyRetainsItsCommentAcrossSupportedUrlForms() {
        for (String value : new String[]{"https://vk.com/wall-7_42?reply=13",
                "https://vk.com/feed?w=wall-7_42%3Freply%3D13",
                "https://vk.com/feed?w=wall-7_42%2Fall%3Freply%3D13"}) {
            NotificationTarget target = NotificationTarget.parse(value);
            assertEquals(NotificationTarget.Kind.POST, target.kind);
            assertEquals(-7, target.ownerId); assertEquals(42, target.itemId); assertEquals(13, target.commentId);
        }
        assertEquals(NotificationTarget.Kind.WEB, NotificationTarget.parse("https://vk.com/wall-7_42?reply=0").kind);
    }

    @Test public void linksWithKeysOrSpecificRepliesKeepTheirFullWebContext() {
        for (String value : new String[]{"https://vk.com/wall-7_42_key",
                "https://vk.com/wall-7_42?access_key=secret",
                "https://vk.com/wall-7_42?reply=13&hash=secret",
                "https://vk.com/wall-7_42?reply=13&reply=14",
                "https://vk.com/feed?w=wall-7_42%3Freply%3D13%26hash%3Dsecret",
                "https://vk.com/photo-7_42#comment13"}) {
            NotificationTarget target = NotificationTarget.parse(value);
            assertNotNull(target); assertEquals(value, NotificationTarget.Kind.WEB, target.kind);
            assertEquals(value, target.url.toString());
        }
        assertEquals("abc_-123", NotificationTarget.safeAccessKey("abc_-123"));
        assertEquals("", NotificationTarget.safeAccessKey("bad&key"));
    }
}
