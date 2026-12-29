package com.vktea.msg.info;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import com.vktea.msg.ChatMessage;
import com.vktea.msg.info.ChatInfoModels.ChatInfo;
import com.vktea.msg.info.ChatInfoModels.Material;
import com.vktea.msg.info.ChatInfoModels.Member;
import com.vktea.msg.info.ChatInfoModels.Members;
import com.vktea.msg.info.ChatInfoModels.Page;
import com.vktea.msg.info.ChatInfoModels.Person;

import org.json.JSONException;
import org.json.JSONObject;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;

@RunWith(RobolectricTestRunner.class)
@Config(sdk = 28)
public class ChatInfoParserTest {
    @Test public void chatInfoReadsCoverRightsAndAdmins() throws Exception {
        JSONObject root = json("{\"response\":{\"items\":[{\"peer\":{\"id\":2000000001,\"type\":\"chat\"},"
                + "\"chat_settings\":{\"title\":\"Synthetic chat\",\"state\":\"in\",\"members_count\":14,"
                + "\"is_admin\":1,\"is_owned\":false,\"admin_ids\":[5,9],"
                + "\"photo\":{\"photo_50\":\"file:///fifty\",\"photo_100\":\"file:///hundred\",\"photo_200\":\"file:///twohundred\"}}},"
                + "{\"peer\":{\"id\":2000000002,\"type\":\"chat\"},\"chat_settings\":{\"title\":\"Other\"}}]}}");
        ChatInfo info = ChatInfoParser.info(root, 2000000001L);
        assertEquals(2000000001L, info.peerId);
        assertEquals("Synthetic chat", info.title);
        assertEquals("file:///twohundred", info.photo);
        assertTrue(info.member() && info.admin && !info.owner);
        assertEquals(14, info.membersCount);
        assertEquals(2, info.adminIds.size());
        assertEquals(Long.valueOf(5L), info.adminIds.get(0));
        assertTrue(info.chat());
    }

    @Test public void nullFieldsBecomeEmptyValues() throws Exception {
        JSONObject root = json("{\"response\":{\"items\":[{\"peer\":{\"id\":2000000003},"
                + "\"chat_settings\":{\"title\":null,\"photo\":null,\"state\":\"left\",\"is_owned\":true}}]}}");
        ChatInfo info = ChatInfoParser.info(root, 2000000003L);
        assertEquals("", info.title);
        assertEquals("", info.photo);
        assertFalse(info.member());
        assertTrue(info.owner && !info.admin);
        assertEquals(0, info.membersCount);
    }

    @Test public void privatePeerIsNamedFromProfilesOrGroups() throws Exception {
        JSONObject user = json("{\"response\":{\"items\":[{\"peer\":{\"id\":41,\"type\":\"user\"}}],"
                + "\"profiles\":[{\"id\":41,\"first_name\":\"Synthetic\",\"last_name\":\"Person\",\"photo_100\":\"file:///p\"}]}}");
        ChatInfo info = ChatInfoParser.info(user, 41L);
        assertEquals("Synthetic Person", info.title);
        assertEquals("file:///p", info.photo);
        assertEquals(2, info.membersCount);
        assertTrue(info.member() && !info.chat() && !info.owner && !info.admin);

        JSONObject group = json("{\"response\":{\"items\":[{\"peer\":{\"id\":-77,\"type\":\"group\"}}],"
                + "\"groups\":[{\"id\":77,\"name\":\"Synthetic Club\",\"photo_100\":\"file:///g\"}]}}");
        assertEquals("Synthetic Club", ChatInfoParser.info(group, -77L).title);
        assertEquals("file:///g", ChatInfoParser.info(group, -77L).photo);
    }

    @Test(expected = JSONException.class)
    public void missingConversationIsAnErrorNotEmptyChat() throws Exception {
        ChatInfoParser.info(json("{\"response\":{\"items\":[]}}"), 2000000009L);
    }

    @Test public void membersPagesMergeWithoutDuplicatesAndCreatorComesFirst() throws Exception {
        JSONObject first = json("{\"response\":{\"count\":3,\"items\":[{\"member_id\":5,\"is_admin\":1,\"invited_by\":9},"
                + "{\"member_id\":9,\"invited_by\":0}],\"profiles\":[{\"id\":5,\"first_name\":\"Ann\",\"sex\":1,\"online\":1},"
                + "{\"id\":9,\"first_name\":\"Sam\",\"last_name\":\"Owner\",\"sex\":2}]}}");
        JSONObject second = json("{\"response\":{\"count\":3,\"items\":[{\"member_id\":7,\"invited_by\":5,\"is_owner\":false},"
                + "{\"member_id\":5,\"invited_by\":9}],\"groups\":[{\"id\":-3,\"name\":\"Club\"}]}}");
        Members merged = ChatInfoParser.merge(ChatInfoParser.members(first), ChatInfoParser.members(second));
        assertEquals(3, merged.items.size());
        assertEquals(3, merged.count);
        Member admin = merged.byId(5), creator = merged.byId(9), invited = merged.byId(7);
        assertEquals("Ann", admin.name);
        assertTrue(admin.admin && admin.online);
        assertEquals("Sam Owner", creator.name);
        Person inviter = merged.inviter(invited);
        assertNotNull(inviter);
        assertEquals("Ann", inviter.name);
        assertEquals(Person.FEMALE, inviter.sex);
        // Создателя никто не приглашал.
        assertNull(merged.inviter(creator));
        assertEquals(Person.MALE, merged.people.get(9L).sex);
        assertEquals("", creator.photo);

        // VK не пометил создателя в списке: права берутся из chat_settings текущего пользователя.
        Members ordered = ChatInfoParser.ordered(ChatInfoParser.withOwner(merged, 9));
        assertEquals(9L, ordered.items.get(0).id);
        assertTrue(ordered.items.get(0).owner && ordered.items.get(0).admin);
        assertEquals(5L, ordered.items.get(1).id);
        assertEquals(7L, ordered.items.get(2).id);
    }

    @Test public void membersSurviveMissingProfiles() throws Exception {
        JSONObject root = json("{\"response\":{\"count\":2,\"items\":[{\"member_id\":12},{\"member_id\":-4}]}}");
        Members members = ChatInfoParser.members(root);
        assertEquals("Пользователь", members.byId(12).name);
        assertEquals("Сообщество", members.byId(-4).name);
        assertTrue(members.byId(-4).group());
    }

    @Test public void materialsReadEveryKindAndSkipVoiceMessages() throws Exception {
        JSONObject root = json("{\"response\":{\"next_from\":\"9438_17\",\"items\":["
                + "{\"message_id\":17,\"attachment\":{\"type\":\"photo\",\"photo\":{\"id\":1,\"owner_id\":5,\"access_key\":\"k\","
                + "\"sizes\":[{\"type\":\"s\",\"url\":\"file:///s\",\"width\":75,\"height\":75},"
                + "{\"type\":\"y\",\"url\":\"file:///y\",\"width\":800,\"height\":600}]}}},"
                + "{\"message_id\":16,\"attachment\":{\"type\":\"video\",\"video\":{\"id\":2,\"owner_id\":-3,\"title\":\"Clip\","
                + "\"duration\":95,\"photo_320\":\"file:///v320\",\"photo_640\":\"file:///v640\",\"access_key\":\"vk\"}}},"
                + "{\"message_id\":15,\"attachment\":{\"type\":\"audio\",\"audio\":{\"id\":3,\"owner_id\":9,\"artist\":\"Band\","
                + "\"title\":\"Track\",\"duration\":180,\"url\":\"file:///mp3\"}}},"
                + "{\"message_id\":14,\"attachment\":{\"type\":\"link\",\"link\":{\"url\":\"https://synthetic.invalid/a\","
                + "\"title\":\"Title\",\"description\":\"Description\",\"photo\":{\"sizes\":[{\"type\":\"p\",\"url\":\"file:///p\",\"width\":200,\"height\":200}]}}}},"
                + "{\"message_id\":13,\"attachment\":{\"type\":\"doc\",\"doc\":{\"id\":4,\"owner_id\":9,\"title\":\"Report.pdf\",\"ext\":\"pdf\","
                + "\"size\":2048,\"url\":\"file:///doc\",\"date\":1700000000,\"type\":1,\"access_key\":\"dk\","
                + "\"preview\":{\"photo\":{\"sizes\":[{\"type\":\"m\",\"url\":\"file:///pm\",\"width\":130,\"height\":98},{\"type\":\"x\",\"url\":\"file:///px\",\"width\":520,\"height\":392}]}}}}},"
                + "{\"message_id\":12,\"attachment\":{\"type\":\"doc\",\"doc\":{\"id\":5,\"owner_id\":9,\"title\":\"Voice.msg\",\"type\":8}}},"
                + "{\"message_id\":11,\"attachment\":{\"type\":\"wall\",\"wall\":{\"id\":6}}},"
                + "{\"message_id\":10,\"attachment\":{\"type\":\"photo\"}}]}}");
        for (String type : new String[]{ChatInfoModels.PHOTO, ChatInfoModels.VIDEO, ChatInfoModels.AUDIO,
                ChatInfoModels.LINK, ChatInfoModels.FILE}) {
            Page<Material> page = ChatInfoParser.materials(root, type);
            assertEquals(type, 1, page.items.size());
            assertEquals(type, "9438_17", page.nextFrom);
            assertTrue(page.hasMore);
            assertEquals(type, -1, page.count);
        }
        Material photo = ChatInfoParser.materials(root, ChatInfoModels.PHOTO).items.get(0);
        assertEquals("file:///y", photo.url);
        assertEquals("file:///y", photo.thumb);
        assertEquals(800, photo.width);
        assertEquals(600, photo.height);
        assertEquals(17, photo.messageId);
        assertEquals("k", photo.accessKey);
        Material video = ChatInfoParser.materials(root, ChatInfoModels.VIDEO).items.get(0);
        assertEquals("file:///v320", video.thumb);
        assertEquals(95, video.duration);
        assertEquals("Clip", video.title);
        assertEquals("vk", video.accessKey);
        Material audio = ChatInfoParser.materials(root, ChatInfoModels.AUDIO).items.get(0);
        assertEquals("Band", audio.subtitle);
        assertEquals("file:///mp3", audio.url);
        Material link = ChatInfoParser.materials(root, ChatInfoModels.LINK).items.get(0);
        assertEquals("https://synthetic.invalid/a", link.url);
        assertEquals("Description", link.subtitle);
        assertEquals("file:///p", link.thumb);
        Material file = ChatInfoParser.materials(root, ChatInfoModels.FILE).items.get(0);
        assertEquals("Report.pdf", file.title);
        assertEquals("pdf", file.ext);
        assertEquals(2048L, file.size);
        assertEquals("file:///px", file.thumb);
        assertEquals(520, file.width);
        assertEquals(392, file.height);
        assertEquals(1700000000L, file.date);
    }

    @Test public void gridPhotoPrefersASizeThatFillsACell() throws Exception {
        assertEquals("file:///q", ChatInfoParser.gridPhoto(json("{\"sizes\":[{\"type\":\"o\",\"url\":\"file:///o\",\"width\":130,\"height\":130},"
                + "{\"type\":\"p\",\"url\":\"file:///p\",\"width\":200,\"height\":200},{\"type\":\"q\",\"url\":\"file:///q\",\"width\":320,\"height\":320}]}")));
        assertEquals("file:///y", ChatInfoParser.gridPhoto(json("{\"sizes\":[{\"type\":\"s\",\"url\":\"file:///s\",\"width\":75,\"height\":75},"
                + "{\"type\":\"y\",\"url\":\"file:///y\",\"width\":800,\"height\":600}]}")));
        assertEquals("file:///130", ChatInfoParser.gridPhoto(json("{\"photo_604\":\" \",\"photo_130\":\"file:///130\"}")));
        assertEquals("", ChatInfoParser.gridPhoto(null));
    }

    @Test public void searchResultsAreNewestFirstAndReportWhetherMoreExist() throws Exception {
        String body = "{\"count\":3,\"items\":[{\"id\":3,\"peer_id\":41,\"date\":300,\"text\":\"new\"},{\"id\":1,\"peer_id\":41,\"date\":100,\"text\":\"old\"},"
                + "{\"id\":2,\"peer_id\":41,\"date\":200,\"text\":\"middle\"}],\"profiles\":[{\"id\":41,\"first_name\":\"Synthetic\",\"last_name\":\"Person\"}]}";
        Page<ChatMessage> all = ChatInfoParser.search(json("{\"response\":" + body + "}"), 41L, 0);
        assertEquals(3, all.items.size());
        assertEquals("new", all.items.get(0).body);
        assertEquals("middle", all.items.get(1).body);
        assertEquals("old", all.items.get(2).body);
        assertEquals("Synthetic Person", all.items.get(0).author);
        assertEquals(3, all.count);
        assertFalse(all.hasMore);
        // Та же страница, но VK насчитал больше совпадений: значит есть следующая страница.
        Page<ChatMessage> part = ChatInfoParser.search(
                json("{\"response\":" + body.replace("\"count\":3", "\"count\":40") + "}"), 41L, 0);
        assertTrue(part.hasMore);
        assertEquals(40, part.count);
        assertFalse(ChatInfoParser.search(json("{\"response\":{\"count\":5,\"items\":[]}}"), 41L, 0).hasMore);
    }

    @Test public void flagsAcceptNumbersBooleansAndText() throws Exception {
        JSONObject flags = json("{\"a\":1,\"b\":true,\"c\":\"1\",\"d\":0,\"e\":null,\"f\":\"true\"}");
        assertTrue(ChatInfoParser.flag(flags, "a") && ChatInfoParser.flag(flags, "b") && ChatInfoParser.flag(flags, "c")
                && ChatInfoParser.flag(flags, "f"));
        assertFalse(ChatInfoParser.flag(flags, "d") || ChatInfoParser.flag(flags, "e") || ChatInfoParser.flag(flags, "missing"));
        assertEquals("x", ChatInfoParser.string(flags, "missing", "x"));
    }

    private static JSONObject json(String text) throws JSONException { return new JSONObject(text); }
}
