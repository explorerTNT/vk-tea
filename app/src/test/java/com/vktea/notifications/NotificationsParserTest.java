package com.vktea.notifications;

import static org.junit.Assert.*;
import org.json.JSONObject;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;

@RunWith(RobolectricTestRunner.class)
@Config(sdk = 28)
public class NotificationsParserTest {
    @Test public void parsesCommentsMentionsAndGroupedFeedbackWithPeopleAndCursor() throws Exception {
        JSONObject data = new JSONObject("{\"response\":{\"count\":3,\"last_viewed\":100,\"next_from\":\"next/1\","
                + "\"profiles\":[{\"id\":5,\"first_name\":\"Иван\",\"last_name\":\"Тест\",\"photo_100\":\"https://example.test/a\"}],"
                + "\"groups\":[{\"id\":7,\"name\":\"Сообщество\"}],\"items\":["
                + "{\"type\":\"comment_post\",\"date\":123,\"feedback\":{\"from_id\":5,\"text\":\"Комментарий\"},\"parent\":{\"owner_id\":-7,\"id\":42,\"text\":\"Пост\"}},"
                + "{\"type\":\"friend_accepted\",\"date\":122,\"feedback\":{\"count\":3,\"items\":[{\"from_id\":5},{\"from_id\":6}]}},"
                + "{\"type\":\"mention\",\"feedback\":{\"owner_id\":-7,\"id\":23,\"text\":\"Упоминание\"}}]}}");
        EventPage page = NotificationsParser.parse(data);
        assertEquals(3, page.items.size()); assertEquals("next/1", page.nextFrom); assertEquals(100, page.lastViewed);
        NotificationEvent comment = page.items.get(0);
        assertEquals("Иван Тест", comment.actorName); assertEquals("Комментарий", comment.text);
        assertEquals("Пост", comment.parentText); assertEquals("https://vk.com/wall-7_42", comment.url);
        assertEquals("Иван Тест и ещё 2", page.items.get(1).actorName);
        assertEquals("https://vk.com/id5", page.items.get(1).url);
        assertEquals("Сообщество", page.items.get(2).actorName); assertEquals("https://vk.com/wall-7_23", page.items.get(2).url);
        try { page.items.clear(); fail(); } catch (UnsupportedOperationException expected) { }
    }
    @Test public void unknownAndCommentParentsNeverBecomeInventedLinks() throws Exception {
        EventPage page = NotificationsParser.parse(new JSONObject("{\"response\":{\"items\":["
                + "{\"type\":\"reply_comment\",\"feedback\":{\"from_id\":44,\"text\":\"Ответ\"},\"parent\":{\"owner_id\":-1,\"id\":7}},"
                + "{\"type\":\"unknown\",\"url\":\"https://evil.invalid\"},"
                + "{\"type\":\"comment_photo\",\"parent\":{\"owner_id\":-1,\"id\":8},\"reply\":{\"text\":\"Текст\"}}]}}"));
        assertEquals("", page.items.get(0).url); assertEquals("", page.items.get(1).url);
        assertEquals("https://vk.com/photo-1_8", page.items.get(2).url); assertEquals("Текст", page.items.get(2).text);
    }
    @Test public void avatarUsesOnlyHttpsAndFallsBackToSafeImage() throws Exception {
        EventPage page = NotificationsParser.parse(new JSONObject("{\"response\":{\"profiles\":["
                + "{\"id\":1,\"first_name\":\"A\",\"photo_100\":\"file:///private\",\"photo_50\":\"https://example.test/avatar\"},"
                + "{\"id\":2,\"first_name\":\"B\",\"photo_100\":\"https://user:password@example.test/avatar\"}],"
                + "\"items\":[{\"type\":\"follow\",\"feedback\":{\"items\":[{\"from_id\":1}]}},"
                + "{\"type\":\"follow\",\"feedback\":{\"items\":[{\"from_id\":2}]}}]}}"));
        assertEquals("https://example.test/avatar", page.items.get(0).actorPhoto);
        assertEquals("", page.items.get(1).actorPhoto);
    }

    @Test public void unifiedFeedbackRetainsOnlyVerifiedVkLinksIncludingMobileDomain() throws Exception {
        EventPage page = NotificationsParser.parse(new JSONObject("{\"response\":{\"items\":["
                + "{\"inner_type\":\"notifications_unified_notification\",\"header\":\"Ответ\",\"action\":{\"url\":\"https://m.vk.com/wall-7_42\"}},"
                + "{\"inner_type\":\"notifications_unified_notification\",\"header\":\"Подмена\",\"action\":{\"url\":\"https://evilvk.com/wall-7_42\"}},"
                + "{\"inner_type\":\"notifications_unified_notification\",\"header\":\"Порт\",\"action\":{\"url\":\"https://vk.com:444/wall-7_42\"}}]}}"));
        assertEquals("https://m.vk.com/wall-7_42", page.items.get(0).url);
        assertEquals("", page.items.get(1).url); assertEquals("", page.items.get(2).url);
    }

    @Test public void unifiedFeedbackTakesTheCommunityAvatarFromTheHeaderLink() throws Exception {
        String photo = "https://sun1.vk.userapi.com/g100.jpg";
        EventPage page = NotificationsParser.parse(new JSONObject("{\"response\":{\"groups\":["
                + "{\"id\":123,\"name\":\"Чайный клуб\",\"photo_100\":\"" + photo + "\"}],\"profiles\":["
                + "{\"id\":7,\"first_name\":\"Анна\",\"last_name\":\"С.\",\"photo_50\":\"https://sun2.vk.userapi.com/p50.jpg\"}],\"items\":["
                + "{\"inner_type\":\"notifications_unified_notification\",\"date\":1700000000,"
                + "\"header\":\"Сообщество '''[club123|Чайный клуб]]''' опубликовало запись [url|Новый сбор]\",\"footer\":\"{date}\","
                + "\"action\":{\"url\":\"https://vk.com/wall-123_456\"}},"
                + "{\"inner_type\":\"notifications_unified_notification\",\"date\":1700000001,\"header\":\"Ответ\","
                + "\"action\":{\"url\":\"https://m.vk.com/wall7_42\"}}]}}"));
        assertEquals("Чайный клуб", page.items.get(0).actorName);
        assertEquals(photo, page.items.get(0).actorPhoto);
        // Без ссылки на автора в заголовке его выдаёт адрес цели: стена пользователя 7.
        assertEquals("Анна С.", page.items.get(1).actorName);
        assertEquals("https://sun2.vk.userapi.com/p50.jpg", page.items.get(1).actorPhoto);
    }

    @Test public void legacyMediaParentPreservesValidAccessKeysWithoutInventingAUrl() throws Exception {
        EventPage page = NotificationsParser.parse(new JSONObject("{\"response\":{\"items\":["
                + "{\"type\":\"comment_photo\",\"parent\":{\"owner_id\":-1,\"id\":8,\"access_key\":\"photo_key\"}},"
                + "{\"type\":\"like_video\",\"parent\":{\"owner_id\":-1,\"id\":9,\"access_key\":\"video_key\"}},"
                + "{\"type\":\"comment_photo\",\"parent\":{\"owner_id\":-1,\"id\":10,\"access_key\":\"bad&key\"}}]}}"));
        assertEquals("https://vk.com/photo-1_8", page.items.get(0).url);
        assertEquals("photo_key", page.items.get(0).accessKey);
        assertEquals("video_key", page.items.get(1).accessKey);
        assertEquals("", page.items.get(2).accessKey);
    }
    @Test public void legacyRepliesUseNestedPostAndFeedbackCommentId() throws Exception {
        EventPage page = NotificationsParser.parse(new JSONObject("{\"response\":{\"items\":["
                + "{\"type\":\"reply_comment\",\"feedback\":{\"cid\":13},"
                + "\"parent\":{\"id\":9,\"post\":{\"owner_id\":-7,\"id\":42}}},"
                + "{\"type\":\"like_comment\",\"parent\":{\"id\":9,\"post\":{\"owner_id\":-7,\"id\":42}}},"
                + "{\"type\":\"reply_comment\",\"feedback\":{\"id\":13},\"parent\":{\"owner_id\":-7,\"id\":9}}]}}"));
        assertEquals("https://vk.com/wall-7_42", page.items.get(0).url);
        assertEquals(13, page.items.get(0).commentId);
        assertEquals("https://vk.com/wall-7_42", page.items.get(1).url);
        assertEquals(9, page.items.get(1).commentId);
        assertEquals("", page.items.get(2).url);
    }

    @Test public void legacyPhotoCommentsPreserveOnlyUngroupedCommentIds() throws Exception {
        EventPage page = NotificationsParser.parse(new JSONObject("{\"response\":{\"items\":["
                + "{\"type\":\"comment_photo\",\"feedback\":{\"id\":13},\"parent\":{\"owner_id\":-7,\"id\":8}},"
                + "{\"type\":\"mention_comment_photo\",\"feedback\":{\"cid\":14},\"parent\":{\"owner_id\":-7,\"id\":8}},"
                + "{\"type\":\"comment_photo\",\"feedback\":{\"id\":15,\"items\":[{\"id\":16}]},\"parent\":{\"owner_id\":-7,\"id\":8}},"
                + "{\"type\":\"like_comment_photo\",\"feedback\":{\"id\":17},\"parent\":{\"owner_id\":-7,\"id\":8}}]}}"));
        assertEquals(13, page.items.get(0).commentId);
        assertEquals(14, page.items.get(1).commentId);
        assertEquals(0, page.items.get(2).commentId);
        assertEquals(0, page.items.get(3).commentId);
        assertEquals("https://vk.com/photo-7_8", page.items.get(0).url);
    }
    @Test public void photoParentIsNotReplacedByEmbeddedWallPost() throws Exception {
        EventPage page = NotificationsParser.parse(new JSONObject("{\"response\":{\"items\":["
                + "{\"type\":\"comment_photo\",\"parent\":{\"owner_id\":-7,\"id\":8,"
                + "\"post\":{\"owner_id\":-9,\"id\":42}}}]}}"));
        assertEquals("https://vk.com/photo-7_8", page.items.get(0).url);
    }

}
