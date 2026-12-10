package com.vktea.msg;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertTrue;
import static org.junit.Assert.fail;

import org.json.JSONArray;
import org.json.JSONObject;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;

/** Entirely synthetic history fixtures; this parser has no network or session dependency. */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 28)
public class ChatHistoryParserTest {
    @Test public void stickerIdentityAndPackAreKeptWithoutMixingOldAndNewIds() throws Exception {
        List<ChatAttachment> parts = only(message(1, 100, 91).put("attachments", array(
                attachment("sticker", object("id", 11, "sticker_id", 42, "product_id", 9)),
                attachment("sticker", object("id", 13)),
                attachment("sticker", object("sticker_id", 15, "product_id", 7, "is_deleted", true))))).attachments;
        assertEquals(42, parts.get(0).id); assertEquals(9, parts.get(0).stickerPackId);
        assertEquals(13, parts.get(1).id); assertEquals(0, parts.get(1).stickerPackId);
        assertEquals(0, parts.get(2).id); assertEquals(0, parts.get(2).stickerPackId);
    }
    @Test public void restrictedLegacyVoiceNeverRetainsAPlayableLinkOrIdentity() throws Exception {
        JSONArray attachments = new JSONArray();
        for (String key : new String[]{"is_deleted", "deleted", "content_restricted"}) {
            JSONObject voice = object(key, true, "duration", 17,
                    "link_ogg", "https://example.invalid/private.ogg", "waveform", array(1, 2));
            JSONObject document = object("id", 23, "owner_id", 91, "access_key", "synthetic",
                    "preview", object("audio_msg", voice));
            attachments.put(attachment("doc", document));
        }
        JSONObject outerRestricted = object("id", 24, "owner_id", 91, "content_restricted", true,
                "preview", object("audio_msg", object("link_ogg", "https://example.invalid/private.ogg")));
        attachments.put(attachment("doc", outerRestricted));
        List<ChatAttachment> parts = only(message(1, 100, 91).put("attachments", attachments)).attachments;
        for (ChatAttachment part : parts) {
            assertEquals("audio_message", part.type);
            assertTrue(part.title.contains("недоступно"));
            assertEquals("", part.url);
            assertEquals("", part.previewUrl);
            assertEquals("", part.accessKey);
            assertEquals(0, part.id);
            assertEquals(0, part.ownerId);
            assertArrayEquals(new int[0], part.waveform());
        }
    }

    @Test public void voiceWaveformsAreSnapshotsForBothVkAttachmentShapes() throws Exception {
        JSONArray directWave = array(0, 7, 31, 12);
        JSONObject direct = object("id", 22, "owner_id", 91, "duration", 9,
                "link_ogg", "https://audio.invalid/voice.ogg", "waveform", directWave);
        JSONObject legacy = object("id", 23, "owner_id", 91, "preview", object("audio_msg",
                object("duration", 17, "waveform", array(3, 18, 30))));
        JSONObject ordinary = object("title", "ordinary.ogg", "ext", "ogg", "waveform", array(1, 2));
        List<ChatAttachment> parts = only(message(1, 100, 91).put("attachments", array(
                attachment("audio_message", direct), attachment("doc", legacy), attachment("doc", ordinary)))).attachments;

        assertArrayEquals(new int[]{0, 7, 31, 12}, parts.get(0).waveform());
        assertArrayEquals(new int[]{3, 18, 30}, parts.get(1).waveform());
        assertEquals("doc", parts.get(2).type);
        assertArrayEquals(new int[0], parts.get(2).waveform());
        directWave.put(0, 31);
        int[] read = parts.get(0).waveform();
        read[1] = 0;
        assertArrayEquals(new int[]{0, 7, 31, 12}, parts.get(0).waveform());
    }

    @Test public void invalidAndRestrictedVoiceWaveformsAreUnavailableAndLargeOnesAreBounded() throws Exception {
        JSONArray large = new JSONArray();
        for (int i = 0; i < 1200; i++) large.put(i % 32);
        JSONObject bad = object("waveform", array(0, "not a sample", 31));
        JSONObject high = object("waveform", array(0, 32));
        JSONObject restricted = object("is_deleted", 1, "waveform", array(3, 18));
        JSONObject oversized = object("waveform", large);
        List<ChatAttachment> parts = only(message(1, 100, 91).put("attachments", array(
                attachment("audio_message", bad), attachment("audio_message", high),
                attachment("audio_message", restricted), attachment("audio_message", oversized)))).attachments;

        assertArrayEquals(new int[0], parts.get(0).waveform());
        assertArrayEquals(new int[0], parts.get(1).waveform());
        assertArrayEquals(new int[0], parts.get(2).waveform());
        int[] limited = parts.get(3).waveform();
        assertEquals(512, limited.length);
        assertEquals(0, limited[0]);
        assertEquals(1199 % 32, limited[limited.length - 1]);
    }

    @Test public void readStateIsOnlyKnownWhenSuppliedForOutgoingMessages() throws Exception {
        List<ChatMessage> rows = ChatHistoryParser.parse(history(
                message(5, 5, 91).put("out", 1).put("read_state", 1),
                message(4, 4, 91).put("out", 1).put("read_state", 0),
                message(3, 3, 91).put("out", 1),
                message(2, 2, 91).put("out", 1).put("read_state", 9),
                message(1, 1, 91).put("read_state", 1)), 91);
        assertEquals(-1, rows.get(0).readState);
        assertEquals(-1, rows.get(1).readState);
        assertEquals(-1, rows.get(2).readState);
        assertEquals(0, rows.get(3).readState);
        assertEquals(1, rows.get(4).readState);
    }
    @Test
    public void unavailableMediaCannotBeOpenedAndLegacyVoiceKeepsItsPlaybackUrl() throws Exception {
        JSONObject restricted = object("id", 9, "owner_id", 91, "content_restricted", 1,
                "access_key", "synthetic", "photo_320", "https://example.invalid/preview",
                "url", "https://example.invalid/video");
        JSONObject voice = object("title", "audio_message.ogg", "ext", "ogg", "size", 10000, "preview", object("audio_msg",
                object("duration", 17, "link_mp3", "https://example.invalid/voice.mp3")));
        List<ChatAttachment> parts = only(message(1, 100, 91).put("attachments", array(
                attachment("video", restricted), attachment("doc", voice), attachment("doc",
                        object("title", "ordinary.ogg", "ext", "ogg", "url", "https://example.invalid/ordinary.ogg"))))).attachments;
        assertTrue(parts.get(0).title.contains("недоступно"));
        assertEquals("", parts.get(0).previewUrl);
        assertEquals("", parts.get(0).url);
        assertEquals(0, parts.get(0).id);
        assertEquals("audio_message", parts.get(1).type);
        assertEquals("Голосовое сообщение", parts.get(1).title);
        assertEquals("https://example.invalid/voice.mp3", parts.get(1).url);
        assertEquals(17, parts.get(1).duration);
        assertEquals("0:17", parts.get(1).subtitle);
        assertEquals("doc", parts.get(2).type);
        assertEquals("ordinary.ogg", parts.get(2).title);
    }

    @Test
    public void chronologicalHistoryResolvesProfilesGroupsAndLegacyOutgoingAuthor() throws Exception {
        JSONObject newest = message(3, 300, 91).put("text", "Synthetic newest");
        JSONObject oldest = message(1, 100, -7).put("text", "Synthetic group message");
        JSONObject middle = object("id", 2, "date", 200, "out", 1, "uid", 91, "body", "Synthetic legacy body");
        JSONObject response = history(newest, oldest, middle);
        response.put("profiles", array(object("id", 91, "first_name", "Synthetic", "last_name", "Person",
                "photo_100", "https://images.invalid/profile?synthetic=1")));
        response.put("groups", array(object("id", 7, "name", "Synthetic community",
                "photo_100", "https://images.invalid/group")));

        List<ChatMessage> rows = ChatHistoryParser.parse(object("response", response), 91);

        assertEquals(Arrays.asList(1L, 2L, 3L), Arrays.asList(rows.get(0).id, rows.get(1).id, rows.get(2).id));
        assertEquals("Synthetic community", rows.get(0).author);
        assertEquals("https://images.invalid/group", rows.get(0).avatar);
        assertEquals(-7, rows.get(0).fromId);
        assertTrue(rows.get(1).out);
        assertEquals("Вы", rows.get(1).author);
        assertEquals("Synthetic legacy body", rows.get(1).body);
        assertEquals("Synthetic Person", rows.get(2).author);
        assertEquals("https://images.invalid/profile?synthetic=1", rows.get(2).avatar);
    }

    @Test
    public void reverseOrderRemainsStableWithinTheSameSecondAndModelsAreSnapshots() throws Exception {
        List<ChatMessage> rows = ChatHistoryParser.parse(history(message(3, 100, 91),
                message(2, 100, 91), message(1, 99, 91)), 91);
        assertEquals(1, rows.get(0).id);
        assertEquals(2, rows.get(1).id);
        assertEquals(3, rows.get(2).id);
        try {
            rows.clear();
            fail("History must be immutable");
        } catch (UnsupportedOperationException expected) { /* snapshot */ }

        ArrayList<ChatAttachment> source = new ArrayList<>();
        source.add(new ChatAttachment("doc", "Synthetic doc", "", "", "", 0, 0, 0, 8, 91, ""));
        ChatMessage message = new ChatMessage(1, false, 91, "", "", "", 100, source);
        source.clear();
        assertEquals(1, message.attachments.size());
        try {
            message.attachments.clear();
            fail("Attachment snapshot must be immutable");
        } catch (UnsupportedOperationException expected) { /* snapshot */ }
    }

    @Test
    public void everyAttachmentRemainsVisibleIncludingUnknownAndUnavailablePayloads() throws Exception {
        JSONObject row = message(1, 100, 91).put("text", "Synthetic text")
                .put("attachments", array(attachment("photo", object("id", 1)),
                        attachment("video", object("id", 2, "title", "Synthetic video")),
                        attachment("audio", object("id", 3, "artist", "Synthetic artist", "title", "Synthetic audio")),
                        attachment("new_attachment_type", object("id", 4)),
                        object("type", "doc"), "Synthetic malformed attachment"));
        ChatMessage message = only(row);

        assertEquals("Synthetic text", message.body);
        assertEquals(6, message.attachments.size());
        assertEquals("photo", message.attachments.get(0).type);
        assertEquals("video", message.attachments.get(1).type);
        assertEquals("audio", message.attachments.get(2).type);
        assertEquals("new_attachment_type", message.attachments.get(3).type);
        for (ChatAttachment part : message.attachments) assertFalse(part.title.trim().isEmpty());
        assertTrue(message.attachments.get(4).title.contains("недоступно"));
        assertEquals("unknown", message.attachments.get(5).type);
    }

    @Test
    public void photoChoosesLargestUncroppedSizeByDimensionsAndPreservesSignedUrl() throws Exception {
        String exactUrl = "https://images.invalid/photo?synthetic=1&cs=1200x1600&sig=synthetic-signature";
        JSONObject photo = object("id", 8, "owner_id", 91, "access_key", "synthetic-key", "sizes", array(
                size("q", "https://images.invalid/crop", 2500, 2500),
                size("y", exactUrl, 1200, 1600),
                size("x", "https://images.invalid/medium", 600, 800),
                size("m", "https://images.invalid/small", 90, 120)));
        ChatAttachment parsed = only(message(1, 100, 91)
                .put("attachments", array(attachment("photo", photo)))).attachments.get(0);

        assertEquals(exactUrl, parsed.previewUrl);
        assertEquals(exactUrl, parsed.url);
        assertEquals(1200, parsed.width);
        assertEquals(1600, parsed.height);
        assertEquals(8, parsed.id);
        assertEquals(91, parsed.ownerId);
        assertEquals("synthetic-key", parsed.accessKey);
    }

    @Test
    public void photoSupportsLegacyFieldsAndUnorderedCropOnlyOrSrcSizes() throws Exception {
        JSONObject legacy = object("photo_130", "https://images.invalid/small",
                "photo_1280", "https://images.invalid/legacy?cs=1280x960&synthetic=1", "width", 4000, "height", 3000);
        JSONObject cropOnly = object("sizes", array(size("p", "https://images.invalid/crop-medium", 400, 300),
                size("r", "https://images.invalid/crop-big", 800, 600), size("o", "https://images.invalid/crop-small", 100, 75)));
        JSONObject srcSize = object("sizes", array(object("type", "x", "src", "https://images.invalid/src", "width", 700, "height", 350)));
        List<ChatAttachment> attachments = only(message(1, 100, 91).put("attachments", array(
                attachment("photo", legacy), attachment("photo", cropOnly), attachment("photo", srcSize)))).attachments;

        assertEquals("https://images.invalid/legacy?cs=1280x960&synthetic=1", attachments.get(0).previewUrl);
        assertEquals(4000, attachments.get(0).width);
        assertEquals(3000, attachments.get(0).height);
        assertEquals("https://images.invalid/crop-big", attachments.get(1).previewUrl);
        assertEquals(800, attachments.get(1).width);
        assertEquals("https://images.invalid/src", attachments.get(2).previewUrl);
        assertEquals(350, attachments.get(2).height);
    }

    @Test
    public void videoSupportsModernImageFirstFrameAndLegacyWithoutSquareAssumptions() throws Exception {
        JSONObject modern = object("id", 8, "owner_id", -7, "title", "Synthetic landscape video", "duration", 65,
                "player", "https://player.invalid/embed?synthetic=1", "access_key", "synthetic-key", "image", array(
                        size("", "https://images.invalid/320", 320, 180),
                        size("", "https://images.invalid/1280?cs=1280x720", 1280, 720),
                        size("", "https://images.invalid/160", 160, 90)));
        JSONObject firstFrame = object("id", 9, "owner_id", 91, "first_frame", array(
                size("", "https://images.invalid/frame-big", 1080, 1920),
                size("", "https://images.invalid/frame-small", 180, 320)));
        JSONObject legacy = object("id", 10, "owner_id", 91, "photo_320", "https://images.invalid/legacy-small",
                "photo_800", "https://images.invalid/legacy-big", "width", 1600, "height", 900);
        List<ChatAttachment> parts = only(message(1, 100, 91).put("attachments", array(
                attachment("video", modern), attachment("video", firstFrame), attachment("video", legacy)))).attachments;

        assertEquals("https://images.invalid/1280?cs=1280x720", parts.get(0).previewUrl);
        assertEquals(1280, parts.get(0).width);
        assertEquals(720, parts.get(0).height);
        assertEquals(65, parts.get(0).duration);
        assertEquals("Видео · 1:05", parts.get(0).subtitle);
        assertEquals("https://player.invalid/embed?synthetic=1", parts.get(0).url);
        assertEquals(-7, parts.get(0).ownerId);
        assertEquals("synthetic-key", parts.get(0).accessKey);
        assertEquals("https://images.invalid/frame-big", parts.get(1).previewUrl);
        assertEquals(1080, parts.get(1).width);
        assertEquals(1920, parts.get(1).height);
        assertEquals("https://images.invalid/legacy-big", parts.get(2).previewUrl);
        assertEquals(1600, parts.get(2).width);
        assertEquals(900, parts.get(2).height);
    }

    @Test
    public void stickerUsesActualUnorderedSizeAndBackgroundOrLegacyFallback() throws Exception {
        JSONObject modern = object("sticker_id", 51, "images", array(
                size("", "https://images.invalid/sticker-wide", 512, 256),
                size("", "https://images.invalid/sticker-small", 64, 32)));
        JSONObject background = object("sticker_id", 52, "images_with_background", array(
                size("", "https://images.invalid/sticker-background", 256, 512)));
        JSONObject legacy = object("id", 53, "photo_128", "https://images.invalid/sticker128",
                "photo_256", "https://images.invalid/sticker256", "width", 256, "height", 128);
        List<ChatAttachment> parts = only(message(1, 100, 91).put("attachments", array(
                attachment("sticker", modern), attachment("sticker", background), attachment("sticker", legacy)))).attachments;
        assertEquals(51, parts.get(0).id);
        assertEquals("https://images.invalid/sticker-wide", parts.get(0).previewUrl);
        assertEquals(512, parts.get(0).width);
        assertEquals(256, parts.get(0).height);
        assertEquals(512, parts.get(1).height);
        assertEquals("https://images.invalid/sticker256", parts.get(2).previewUrl);
        assertEquals(128, parts.get(2).height);
    }

    @Test public void musicKeepsArtistIdentityAndRestrictionsSeparateFromDocuments() throws Exception {
        JSONObject music = object("id", 32, "owner_id", -91, "title", "Synthetic song",
                "artist", "Synthetic artist", "duration", 125, "access_key", "synthetic_key");
        JSONObject restricted = object("id", 33, "owner_id", -91, "title", "Unavailable song",
                "artist", "Synthetic artist", "content_restricted", 1,
                "url", "https://audio.invalid/restricted");
        JSONObject document = object("title", "ordinary.ogg", "ext", "ogg", "url", "https://audio.invalid/file.ogg");
        JSONObject legacy = object("aid", 34, "owner_id", 91, "title", "Legacy song");
        JSONObject markedRestricted = object("id", 35, "owner_id", 91, "is_restricted", true);
        JSONObject markedUnavailable = object("id", 36, "owner_id", 91, "is_available", false);
        JSONObject numericUnavailable = object("id", 37, "owner_id", 91, "is_available", 0);
        List<ChatAttachment> parts = only(message(1, 100, 91).put("attachments", array(
                attachment("audio", music), attachment("audio", restricted), attachment("doc", document),
                attachment("audio", legacy), attachment("audio", markedRestricted),
                attachment("audio", markedUnavailable), attachment("audio", numericUnavailable)))).attachments;
        assertEquals("audio", parts.get(0).type);
        assertEquals("Synthetic song", parts.get(0).title);
        assertEquals("Synthetic artist", parts.get(0).audioArtist);
        assertEquals("Synthetic artist · 2:05", parts.get(0).subtitle);
        assertEquals(-91, parts.get(0).ownerId);
        assertEquals(32, parts.get(0).id);
        assertEquals("synthetic_key", parts.get(0).accessKey);
        assertTrue(ChatAudioPlayer.canPlay(parts.get(0)));
        assertFalse(ChatAudioPlayer.canPlay(parts.get(1)));
        assertEquals("", parts.get(1).url);
        assertEquals("doc", parts.get(2).type);
        assertFalse(ChatAudioPlayer.canPlay(parts.get(2)));
        assertEquals(34, parts.get(3).id);
        assertTrue(ChatAudioPlayer.canPlay(parts.get(3)));
        assertFalse(ChatAudioPlayer.canPlay(parts.get(4)));
        assertFalse(ChatAudioPlayer.canPlay(parts.get(5)));
        assertFalse(ChatAudioPlayer.canPlay(parts.get(6)));
    }

    @Test
    public void documentLinkAndVoiceKeepUsefulMetadataAndProperPreviewDimensions() throws Exception {
        JSONObject document = object("id", 21, "owner_id", 91, "title", "Synthetic.pdf", "ext", "pdf", "size", 2048,
                "url", "https://docs.invalid/file?synthetic=1", "preview", object("photo", object("sizes", array(
                        size("x", "https://images.invalid/document", 1200, 800),
                        size("q", "https://images.invalid/document-crop", 1600, 1600)))));
        JSONObject link = object("title", "Synthetic site", "url", "https://site.invalid/?synthetic=1",
                "description", "Synthetic description", "photo", object("sizes", array(size("x", "https://images.invalid/link", 600, 300))));
        JSONObject voice = object("id", 22, "owner_id", 91, "duration", 9, "link_mp3", "https://audio.invalid/voice?synthetic=1");
        List<ChatAttachment> parts = only(message(1, 100, 91).put("attachments", array(
                attachment("doc", document), attachment("link", link), attachment("audio_message", voice)))).attachments;

        assertEquals("Synthetic.pdf", parts.get(0).title);
        assertEquals("PDF · 2.0 КБ", parts.get(0).subtitle);
        assertEquals("https://images.invalid/document", parts.get(0).previewUrl);
        assertEquals(1200, parts.get(0).width);
        assertEquals(800, parts.get(0).height);
        assertEquals("https://docs.invalid/file?synthetic=1", parts.get(0).url);
        assertEquals("https://site.invalid/?synthetic=1", parts.get(1).url);
        assertEquals("Synthetic description", parts.get(1).subtitle);
        assertEquals(600, parts.get(1).width);
        assertEquals(300, parts.get(1).height);
        assertEquals("Голосовое сообщение", parts.get(2).title);
        assertEquals("0:09", parts.get(2).subtitle);
        assertEquals("https://audio.invalid/voice?synthetic=1", parts.get(2).url);
    }

    @Test
    public void modernHistoryReplyMessageKeepsOriginalId() throws Exception {
        // Живой дамп messages.getHistory v5.92 (18.11.2026): ответ несёт полный reply_message
        // с id оригинала и пустой fwd_messages.
        JSONObject quoted = new JSONObject("{\"id\":982880,\"date\":1794276254,"
                + "\"from_id\":435029022,\"text\":\"quoted\",\"attachments\":[],"
                + "\"conversation_message_id\":10239,\"peer_id\":435029022}");
        JSONObject row = new JSONObject("{\"id\":983255,\"date\":1794974533,\"out\":1,"
                + "\"from_id\":435029022,\"text\":\"my answer\",\"attachments\":[],"
                + "\"conversation_message_id\":10243,\"peer_id\":435029022,"
                + "\"reply_message\":" + quoted + ",\"fwd_messages\":[]}");
        ChatMessage parsed = ChatHistoryParser.parse(history(row), 435029022).get(0);
        assertNotNull(parsed.replyTo);
        assertEquals(982880, parsed.replyTo.id);
        assertEquals("quoted", parsed.replyTo.body);
        assertEquals(435029022, parsed.replyTo.peerId);
        assertTrue(parsed.forwarded.isEmpty());
    }

    @Test
    public void repliesAndForwardedMessagesAreStructuredRowsWithAuthorsAndContent() throws Exception {        JSONObject reply = message(4, 90, 91).put("text", "Synthetic quoted text");
        JSONObject forward = message(5, 80, -7).put("attachments", array(attachment("doc", object("title", "Synthetic report"))));
        JSONObject nested = message(6, 70, 91).put("fwd_messages", array(message(7, 60, 91).put("text", "Synthetic nested text")));
        JSONObject row = message(8, 100, 91).put("text", "Synthetic current text")
                .put("reply_message", reply).put("fwd_messages", array(forward, nested));
        JSONObject data = history(row).put("profiles", array(object("id", 91, "first_name", "Synthetic", "last_name", "Person")))
                .put("groups", array(object("id", 7, "name", "Synthetic community")));
        ChatMessage parsed = ChatHistoryParser.parse(data, 91).get(0);

        assertEquals("Synthetic current text", parsed.body);
        assertEquals(Collections.emptyList(), parsed.attachments);
        assertNotNull(parsed.replyTo);
        assertEquals(4, parsed.replyTo.id);
        assertEquals("Synthetic Person", parsed.replyTo.author);
        assertEquals("Synthetic quoted text", parsed.replyTo.body);
        assertEquals(2, parsed.forwarded.size());
        assertEquals("Synthetic community", parsed.forwarded.get(0).author);
        assertEquals("Synthetic report", parsed.forwarded.get(0).attachments.get(0).title);
        assertEquals(1, parsed.forwarded.get(1).forwarded.size());
        assertEquals("Synthetic nested text", parsed.forwarded.get(1).forwarded.get(0).body);
    }

    @Test
    public void malformedRowsDeletedMessagesAndUnknownServiceActionsNeverBecomeBlankBubbles() throws Exception {
        assertTrue(ChatHistoryParser.parse(null, 91).isEmpty());
        assertTrue(ChatHistoryParser.parse(object("error", object("error_code", 1)), 91).isEmpty());
        JSONObject deleted = message(1, 100, 91).put("deleted", true);
        JSONObject action = message(2, 101, 91).put("action", object("type", "synthetic_new_action"));
        JSONObject unavailableVideo = message(3, 102, 91).put("attachments", array(
                attachment("video", object("id", 9, "content_restricted", 24, "url", "https://video.invalid/restricted"))));
        JSONObject data = object("items", array("Synthetic invalid item", JSONObject.NULL, deleted, action, unavailableVideo));
        List<ChatMessage> rows = ChatHistoryParser.parse(data, 91);

        assertEquals(3, rows.size());
        assertEquals("Сообщение удалено", rows.get(0).body);
        assertEquals("Событие беседы", rows.get(1).body);
        assertTrue(rows.get(2).attachments.get(0).title.contains("недоступно"));
        assertEquals("", rows.get(2).attachments.get(0).url);
    }

    private static ChatMessage only(JSONObject row) throws Exception {
        return ChatHistoryParser.parse(history(row), 91).get(0);
    }

    private static JSONObject message(long id, long date, long from) throws Exception {
        return object("id", id, "date", date, "from_id", from, "out", 0, "text", "");
    }

    private static JSONObject history(JSONObject... messages) throws Exception {
        return object("items", array((Object[]) messages));
    }

    private static JSONObject attachment(String type, JSONObject payload) throws Exception {
        return object("type", type, type, payload);
    }

    private static JSONObject size(String type, String url, int width, int height) throws Exception {
        return object("type", type, "url", url, "width", width, "height", height);
    }

    private static JSONObject object(Object... values) throws Exception {
        JSONObject object = new JSONObject();
        for (int index = 0; index < values.length; index += 2) object.put((String) values[index], values[index + 1]);
        return object;
    }

    @Test public void sharedPostRetainsAllPhotosInOrderAndSkipsRestrictedMedia() throws Exception {
        JSONObject wide = object("id", 11, "owner_id", -3, "sizes", array(object("url", "https://images.invalid/wide", "width", 1200, "height", 600)));
        JSONObject tall = object("id", 12, "owner_id", -3, "sizes", array(object("url", "https://images.invalid/tall", "width", 500, "height", 1000)));
        JSONObject hidden = object("id", 13, "owner_id", -3, "is_deleted", true, "sizes", array(object("url", "https://images.invalid/private", "width", 1, "height", 1)));
        JSONObject wall = object("id", 99, "owner_id", -3, "text", "Synthetic post", "attachments", array(
                attachment("photo", wide), attachment("video", object("id", 44)),
                attachment("photo", tall), attachment("photo", hidden)));
        ChatAttachment parsed = only(message(1, 100, 91).put("attachments", array(attachment("wall", wall)))).attachments.get(0);
        assertEquals(2, parsed.wallPhotos.size());
        assertEquals(11, parsed.wallPhotos.get(0).id);
        assertEquals(12, parsed.wallPhotos.get(1).id);
        assertEquals(1200, parsed.wallPhotos.get(0).width);
        assertEquals(1000, parsed.wallPhotos.get(1).height);
        assertEquals("https://images.invalid/tall", parsed.wallPhotos.get(1).previewUrl);
        assertEquals(99, parsed.id);
        try { parsed.wallPhotos.clear(); fail("wall photos must be immutable"); } catch (UnsupportedOperationException expected) { }
        JSONObject reshared = object("id", 101, "owner_id", -3, "copy_history", array(wall));
        assertEquals(2, only(message(2, 100, 91).put("attachments", array(attachment("wall", reshared)))).attachments.get(0).wallPhotos.size());
        JSONObject hiddenOnly = object("id", 102, "owner_id", -3, "attachments", array(attachment("photo", hidden)));
        ChatAttachment hiddenWall = only(message(4, 100, 91).put("attachments", array(attachment("wall", hiddenOnly)))).attachments.get(0);
        assertTrue(hiddenWall.wallPhotos.isEmpty());
        assertEquals("", hiddenWall.previewUrl);
        assertEquals(null, hiddenWall.viewerPhoto);
        reshared.put("is_deleted", true);
        assertTrue(only(message(3, 100, 91).put("attachments", array(attachment("wall", reshared)))).attachments.get(0).wallPhotos.isEmpty());
    }

    private static JSONArray array(Object... values) {
        JSONArray array = new JSONArray();
        for (Object value : values) array.put(value);
        return array;
    }
}
