package com.vktea.msg;

import static org.junit.Assert.*;

import android.content.Context;
import android.content.res.Configuration;
import android.text.Layout;
import android.view.ContextThemeWrapper;
import android.view.View;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.SeekBar;
import android.widget.TextView;

import androidx.recyclerview.widget.RecyclerView;

import com.vktea.R;

import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.annotation.Config;
import org.robolectric.annotation.GraphicsMode;
import org.robolectric.annotation.LooperMode;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Calendar;
import java.util.Collections;
import java.util.List;

/** Synthetic models and an inert drawable loader exercise real Android row measurement. */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 28)
@LooperMode(LooperMode.Mode.PAUSED)
public class ChatMessagesAdapterTest {
    private final FakeImages images = new FakeImages();
    private final List<ChatAttachment> clicked = new ArrayList<>();
    private final List<Object> quoteClicks = new ArrayList<>();
    private final List<Long> authorClicks = new ArrayList<>();
    private final ChatMessagesAdapter adapter = new ChatMessagesAdapter(new ChatMessagesAdapter.Callback() {
        @Override public void onAttachmentClicked(ChatAttachment attachment) { clicked.add(attachment); }
        @Override public void onQuoteClicked(long messageId) { quoteClicks.add(messageId); }
        @Override public void onAuthorClicked(long fromId) { authorClicks.add(fromId); }
    }, images);

    @Test public void styleBLeavesStandaloneStickersTransparentWhenRowsAreReused() {
        Context context = new ContextThemeWrapper(RuntimeEnvironment.getApplication(), R.style.Theme_VKTea);
        android.content.SharedPreferences prefs = context.getSharedPreferences("appearance", Context.MODE_PRIVATE);
        prefs.edit().putBoolean("style_b", true).commit();
        try {
            ChatAttachment sticker = attachment("sticker", "Стикер", "https://example.invalid/sticker.png", 128, 128, 0);
            ChatMessagesAdapter.Holder holder = adapter.onCreateViewHolder(new FrameLayout(context), 1);
            assertEquals(android.view.ViewGroup.LayoutParams.WRAP_CONTENT, holder.date.getLayoutParams().width);
            assertNotNull(holder.date.getBackground());
            adapter.replaceAll(Collections.singletonList(message(true, 1, "Текст")));
            adapter.onBindViewHolder(holder, 0);
            assertNotNull(holder.bubble.getBackground());
            adapter.replaceAll(Collections.singletonList(message(true, 2, "", sticker)));
            adapter.onBindViewHolder(holder, 0);
            assertNull(holder.bubble.getBackground());
            assertTrue(holder.attachments.getChildAt(0).performClick());
            assertSame(sticker, clicked.get(clicked.size() - 1));
        } finally {
            prefs.edit().remove("style_b").commit();
        }
    }

    @Test public void standaloneStickersAreTransparentAndRecyclingRestoresPhotoBubbles() {
        Context context = new ContextThemeWrapper(RuntimeEnvironment.getApplication(), R.style.Theme_VKTea);
        ChatAttachment sticker = attachment("sticker", "Стикер", "https://example.invalid/sticker.png", 128, 128, 0);
        ChatAttachment photo = attachment("photo", "Фото", "https://example.invalid/photo.png", 128, 128, 0);
        for (boolean out : new boolean[]{false, true}) {
            ChatMessagesAdapter.Holder holder = adapter.onCreateViewHolder(new FrameLayout(context), out ? 1 : 0);
            adapter.replaceAll(Collections.singletonList(message(out, 1, "  ", sticker)));
            adapter.onBindViewHolder(holder, 0);
            assertNull(holder.bubble.getBackground());
            assertEquals(View.GONE, holder.text.getVisibility());
            assertFalse(holder.time.getText().toString().isEmpty());
            View child = holder.attachments.getChildAt(0);
            ChatMediaPreview preview = child.findViewById(R.id.chat_attachment_media);
            ImageView image = child.findViewById(R.id.chat_attachment_image);
            assertNull(preview.getBackground());
            assertNull(image.getDrawable());
            measure(holder.itemView, 380);
            assertTrue(preview.getWidth() <= dp(context, 160));
            assertEquals(preview.getWidth(), preview.getHeight());
            assertInsideRow(holder, 380);
            assertTrue(child.performClick());
            assertSame(sticker, clicked.get(clicked.size() - 1));

            Object statePayload = org.robolectric.util.ReflectionHelpers.getStaticField(ChatMessagesAdapter.class, "PAYLOAD_STATE");
            adapter.setSelectedIds(Collections.singleton(1L));
            adapter.onBindViewHolder(holder, 0, Collections.singletonList(statePayload));
            assertNull(holder.bubble.getBackground());
            assertTrue(holder.row.isSelected());
            assertNotNull(holder.row.getBackground());
            adapter.setSelectedIds(null);
            adapter.onBindViewHolder(holder, 0, Collections.singletonList(statePayload));
            assertNull(holder.bubble.getBackground());
            assertNull(holder.row.getBackground());

            adapter.onViewRecycled(holder);
            adapter.replaceAll(Collections.singletonList(message(out, 2, "", photo)));
            adapter.onBindViewHolder(holder, 0);
            assertNotNull(holder.bubble.getBackground());
            assertNotNull(holder.attachments.getChildAt(0).findViewById(R.id.chat_attachment_media).getBackground());
        }
    }

    @Test public void stickerWithContextKeepsBubbleAndSelectionActsOnMessage() {
        Context context = new ContextThemeWrapper(RuntimeEnvironment.getApplication(), R.style.Theme_VKTea);
        ChatAttachment sticker = attachment("sticker", "Стикер", "https://example.invalid/sticker.png", 128, 128, 0);
        List<Long> messageClicks = new ArrayList<>(), longClicks = new ArrayList<>();
        List<ChatAttachment> attachmentClicks = new ArrayList<>();
        ChatMessagesAdapter local = new ChatMessagesAdapter(new ChatMessagesAdapter.Callback() {
            @Override public void onAttachmentClicked(ChatAttachment value) { attachmentClicks.add(value); }
            @Override public void onMessageClicked(ChatMessage value) { messageClicks.add(value.id); }
            @Override public void onMessageLongClicked(ChatMessage value) { longClicks.add(value.id); }
        }, images);
        ChatMessagesAdapter.Holder holder = local.onCreateViewHolder(new FrameLayout(context), 1);
        local.replaceAll(Collections.singletonList(message(true, 7, "", sticker)));
        local.onBindViewHolder(holder, 0);
        assertTrue(holder.attachments.getChildAt(0).performLongClick());
        assertEquals(Collections.singletonList(7L), longClicks);
        local.setSelectionMode(true);
        local.onBindViewHolder(holder, 0);
        assertTrue(holder.attachments.getChildAt(0).performClick());
        assertEquals(Collections.singletonList(7L), messageClicks);
        assertTrue(attachmentClicks.isEmpty());

        local.setSelectionMode(false);
        local.replaceAll(Collections.singletonList(message(true, 8, "Текст", sticker)));
        local.onBindViewHolder(holder, 0);
        assertNotNull(holder.bubble.getBackground());
        ChatMessage quote = message(false, 40, "Цитата");
        ChatMessage withReply = new ChatMessage(9, true, 42, "", "", "", time(),
                Collections.singletonList(sticker), -1, Collections.emptyList(), quote);
        local.replaceAll(Collections.singletonList(withReply));
        local.onBindViewHolder(holder, 0);
        assertNotNull(holder.bubble.getBackground());
        ChatMessage withForward = new ChatMessage(10, true, 42, "", "", "", time(),
                Collections.singletonList(sticker), -1, Collections.singletonList(quote), null);
        local.replaceAll(Collections.singletonList(withForward));
        local.onBindViewHolder(holder, 0);
        assertNotNull(holder.bubble.getBackground());
        ChatAttachment noPreview = attachment("sticker", "Стикер", "", 0, 0, 0);
        local.replaceAll(Collections.singletonList(message(true, 11, "", noPreview)));
        local.onBindViewHolder(holder, 0);
        assertNotNull(holder.bubble.getBackground());
    }

    @Test public void amoledMessageTextRemainsReadableForBothDirectionsAndSelection() {
        ContextThemeWrapper context = new ContextThemeWrapper(RuntimeEnvironment.getApplication(), R.style.Theme_VKTea);
        context.getTheme().applyStyle(R.style.TeaPaletteNight, true);
        context.getTheme().applyStyle(R.style.TeaPaletteAMOLED, true);
        for (boolean outgoing : new boolean[]{false, true}) {
            adapter.replaceAll(Collections.singletonList(message(outgoing, 12, "Synthetic")));
            ChatMessagesAdapter.Holder holder = adapter.onCreateViewHolder(new FrameLayout(context), outgoing ? 1 : 0);
            adapter.setSelectedIds(null);
            adapter.onBindViewHolder(holder, 0);
            assertEquals(0xffe4e8ec, holder.text.getCurrentTextColor());
            adapter.setSelectedIds(Collections.singleton(12L));
            adapter.onBindViewHolder(holder, 0);
            assertEquals(0xffe4e8ec, holder.text.getCurrentTextColor());
        }
    }

    @Test @GraphicsMode(GraphicsMode.Mode.NATIVE)
    public void selectedIndicatorSurvivesUnchangedOrUnreadableHighlightAndIsClearedWhenRecycled() {
        int dark = 0xff767676, white = 0xffffffff;
        assertEquals(dark, ChatMessagesAdapter.selectionBackground(dark, white, dark));
        assertEquals(dark, ChatMessagesAdapter.selectionBackground(dark, white, white));
        ContextThemeWrapper context = new ContextThemeWrapper(RuntimeEnvironment.getApplication(), R.style.Theme_VKTea);
        context.getTheme().applyStyle(R.style.TeaPaletteNight, true);
        context.getTheme().applyStyle(R.style.TeaPaletteAMOLED, true);
        adapter.replaceAll(Collections.singletonList(message(false, 12, "Synthetic")));
        ChatMessagesAdapter.Holder holder = adapter.onCreateViewHolder(new FrameLayout(context), 0);
        adapter.setSelectedIds(Collections.singleton(12L));
        adapter.onBindViewHolder(holder, 0);
        assertTrue(holder.row.isSelected());
        assertTrue(holder.row.getBackground() instanceof android.graphics.drawable.GradientDrawable);
        android.graphics.Bitmap rendered = android.graphics.Bitmap.createBitmap(80, 40, android.graphics.Bitmap.Config.ARGB_8888);
        android.graphics.drawable.Drawable outline = holder.row.getBackground();
        outline.setBounds(0, 0, rendered.getWidth(), rendered.getHeight());
        outline.draw(new android.graphics.Canvas(rendered));
        int borderPixel = rendered.getPixel(40, 0);
        assertTrue("Outline must be visible against the black page", android.graphics.Color.alpha(borderPixel) > 0);
        assertEquals(white & 0x00ffffff, borderPixel & 0x00ffffff);
        assertEquals(0, android.graphics.Color.alpha(rendered.getPixel(40, 20)));
        adapter.setSelectedIds(null);
        adapter.onBindViewHolder(holder, 0);
        assertFalse(holder.row.isSelected());
        assertNull(holder.row.getBackground());
    }

    @Test public void linksUseReadableFallbackWhenAccentMatchesBubble() {
        assertEquals(0xffffffff, ChatMessagesAdapter.readableLinkColor(0xff242728, 0xff242728, 0xffffffff));
        assertEquals(0xff91b9df, ChatMessagesAdapter.readableLinkColor(0xff91b9df, 0xff242728, 0xffffffff));
        ContextThemeWrapper context = new ContextThemeWrapper(RuntimeEnvironment.getApplication(), R.style.Theme_VKTea);
        context.getTheme().applyStyle(R.style.TeaPaletteNight, true);
        context.getTheme().applyStyle(R.style.TeaPaletteAMOLED, true);
        adapter.replaceAll(Collections.singletonList(message(false, 12, "https://example.invalid")));
        ChatMessagesAdapter.Holder holder = adapter.onCreateViewHolder(new FrameLayout(context), 0);
        adapter.onBindViewHolder(holder, 0);
        android.text.Spanned body = (android.text.Spanned) holder.text.getText();
        android.text.style.ForegroundColorSpan[] links = body.getSpans(0, body.length(), android.text.style.ForegroundColorSpan.class);
        assertEquals(1, links.length);
        int background = holder.bubble.getBackgroundTintList().getDefaultColor();
        assertTrue(androidx.core.graphics.ColorUtils.calculateContrast(links[0].getForegroundColor(), background) >= 4.5);
    }

    @Test @Config(qualifiers = "night") public void quotesAndNestedForwardsAreReadableInBothBubbleDirections() {
        ContextThemeWrapper context = new ContextThemeWrapper(RuntimeEnvironment.getApplication(), R.style.Theme_VKTea);
        context.getTheme().applyStyle(R.style.TeaPaletteNight, true);
        assertQuoteAndForwardsReadable(context);
    }

    @Test public void customPaletteQuotesAndForwardsUseSemanticBubbleText() {
        ContextThemeWrapper context = new ContextThemeWrapper(RuntimeEnvironment.getApplication(), R.style.Theme_VKTea);
        context.getTheme().applyStyle(R.style.TeaPaletteCustom, true);
        assertQuoteAndForwardsReadable(context);
        // A valid custom palette may choose an accent or summary color equal to its bubble.
        // Fall back to the main text for both normal and selected bubble backgrounds.
        assertEquals(0xff202020, ChatMessagesAdapter.readableHeaderColor(0xffeeeeee,
                0xffeeeeee, 0xffdddddd, 0xff202020));
        assertEquals(0xff202020, ChatMessagesAdapter.readableHeaderColor(0xff999999,
                0xffeeeeee, 0xff999999, 0xff202020));
    }

    private void assertQuoteAndForwardsReadable(Context context) {
        ChatMessage quote = new ChatMessage(80, false, 1, "Автор цитаты", "", "Цитата", 100,
                Collections.emptyList());
        ChatMessage nested = new ChatMessage(91, false, 2, "Вложенный автор", "", "Вложенный текст", 101,
                Collections.emptyList());
        ChatMessage fwd = new ChatMessage(90, false, 3, "Автор", "", "Пересланный текст", 102,
                Collections.emptyList(), -1, Collections.singletonList(nested), null);
        for (boolean outgoing : new boolean[]{false, true}) {
            ChatMessage message = new ChatMessage(12, outgoing, 0, "", "", "Текст", 103,
                    Collections.emptyList(), -1, Collections.singletonList(fwd), quote);
            adapter.replaceAll(Collections.singletonList(message));
            adapter.setSelectedIds(null);
            ChatMessagesAdapter.Holder holder = adapter.onCreateViewHolder(new FrameLayout(context), outgoing ? 1 : 0);
            adapter.onBindViewHolder(holder, 0);
            int bubble = holder.bubble.getBackgroundTintList().getDefaultColor();
            TextView replyName = holder.header.findViewById(R.id.reply_name);
            TextView replyText = holder.header.findViewById(R.id.reply_text);
            TextView forwardName = holder.header.findViewById(R.id.fwd_name);
            TextView forwardTime = holder.header.findViewById(R.id.fwd_time);
            TextView forwardText = holder.header.findViewById(R.id.fwd_text);
            View nestedBlock = holder.header.findViewById(R.id.fwd_nested);
            TextView nestedText = nestedBlock.findViewById(R.id.fwd_text);
            assertNotNull(replyName); assertNotNull(replyText); assertNotNull(forwardText); assertNotNull(nestedText);
            assertEquals(holder.text.getCurrentTextColor(), forwardText.getCurrentTextColor());
            assertEquals(holder.text.getCurrentTextColor(), nestedText.getCurrentTextColor());
            for (TextView text : new TextView[]{replyName, replyText, forwardName, forwardTime, forwardText, nestedText})
                assertTrue("Unreadable " + text.getText(),
                        androidx.core.graphics.ColorUtils.calculateContrast(text.getCurrentTextColor(), bubble) >= 4.5);
            adapter.setSelectedIds(Collections.singleton(12L));
            adapter.onBindViewHolder(holder, 0);
            int selected = holder.bubble.getBackgroundTintList().getDefaultColor();
            for (int id : new int[]{R.id.reply_name, R.id.reply_text, R.id.fwd_name, R.id.fwd_time, R.id.fwd_text}) {
                TextView text = holder.header.findViewById(id);
                assertTrue(androidx.core.graphics.ColorUtils.calculateContrast(text.getCurrentTextColor(), selected) >= 4.5);
            }
        }
    }

    @Test public void appendingHistoryKeepsExistingRowsInsteadOfRemovingThem() {
        List<ChatMessage> history = new ArrayList<>();
        for (int i = 1; i <= 40; i++) history.add(message(false, i, "Сообщение " + i));
        adapter.replaceAll(history);
        final int[] removed = {0};
        final int[] inserted = {0};
        adapter.registerAdapterDataObserver(new RecyclerView.AdapterDataObserver() {
            @Override public void onItemRangeRemoved(int start, int count) { removed[0] += count; }
            @Override public void onItemRangeInserted(int start, int count) { inserted[0] += count; }
        });
        List<ChatMessage> refreshed = new ArrayList<>(history);
        refreshed.add(message(false, 41, "Новое сообщение"));
        adapter.replaceAll(refreshed);
        assertEquals(0, removed[0]);
        assertEquals(1, inserted[0]);
        assertEquals(41, adapter.getItemCount());
        assertEquals(19, adapter.findMessagePosition(20));
    }

    @Test public void zeroIdAndChangedDirectionDoNotReuseOldRows() {
        adapter.replaceAll(Arrays.asList(message(false, 0, "без id"), message(false, 5, "входящее")));
        final int[] removed = {0};
        final int[] inserted = {0};
        adapter.registerAdapterDataObserver(new RecyclerView.AdapterDataObserver() {
            @Override public void onItemRangeRemoved(int start, int count) { removed[0] += count; }
            @Override public void onItemRangeInserted(int start, int count) { inserted[0] += count; }
        });
        adapter.replaceAll(Arrays.asList(message(false, 0, "другое без id"), message(true, 5, "исходящее")));
        assertEquals(2, removed[0]);
        assertEquals(2, inserted[0]);
        assertEquals(1, adapter.getItemViewType(1));
    }

    @Test public void quoteWithOriginalIdTapsToMessageInsteadOfProfile() {
        ChatMessage quoted = new ChatMessage(982880, false, 42, "Автор", "", "Текст цитаты", 100,
                Collections.emptyList(), -1, Collections.emptyList(), null);
        quoted.peerId = 91;
        ChatMessage answer = new ChatMessage(983255, true, 0, "", "", "Ответ", 200,
                Collections.emptyList(), -1, Collections.emptyList(), quoted);
        adapter.replaceAll(Collections.singletonList(answer));
        ChatMessagesAdapter.Holder holder = bind(0, 320, 1f);
        View quote = holder.header.findViewById(R.id.reply_name).getParent() instanceof View
                ? (View) holder.header.findViewById(R.id.reply_name).getParent().getParent() : null;
        assertNotNull(quote);
        assertNotNull(quote.hasOnClickListeners());
        quote.performClick();
        assertEquals(Collections.singletonList(982880L), quoteClicks);
        assertTrue(authorClicks.isEmpty());
    }

    @Test public void readIndicatorAppearsOnlyForKnownOutgoingStateAndRecyclingClearsIt() {
        ChatMessage unread = new ChatMessage(1, true, 0, "", "", "Text", 100,
                Collections.emptyList(), 0);
        ChatMessage read = new ChatMessage(2, true, 0, "", "", "Text", 100,
                Collections.emptyList(), 1);
        ChatMessage unknown = new ChatMessage(3, true, 0, "", "", "Text", 100,
                Collections.emptyList());
        adapter.replaceAll(Collections.singletonList(unread));
        ChatMessagesAdapter.Holder holder = bind(0, 320, 1f);
        assertTrue(holder.time.getContentDescription().toString().contains("Отправлено, не прочитано"));
        assertNotNull(holder.time.getCompoundDrawablesRelative()[0]);
        adapter.replaceAll(Collections.singletonList(read));
        adapter.onBindViewHolder(holder, 0);
        assertTrue(holder.time.getContentDescription().toString().contains("Прочитано"));
        assertNull(holder.time.getCompoundDrawablesRelative()[0]);
        adapter.replaceAll(Collections.singletonList(unknown));
        adapter.onBindViewHolder(holder, 0);
        assertTrue(holder.time.getContentDescription().toString().contains("Отправлено, не прочитано"));
        assertNotNull(holder.time.getCompoundDrawablesRelative()[0]);
    }

    @Test @GraphicsMode(GraphicsMode.Mode.NATIVE)
    public void outgoingLongUnbrokenTextFitsNarrowLargeFontAndLandscape() {
        String body = "Synthetic text https://example.invalid/" + repeat("UnbrokenSegment", 35)
                + "\nПоследняя строка сообщения";
        adapter.replaceAll(Collections.singletonList(message(true, 1, body)));
        for (int width : new int[]{280, 320, 380, 640}) {
            ChatMessagesAdapter.Holder holder = bind(0, width, 1.5f);
            assertInsideRow(holder, width);
            Layout text = holder.text.getLayout();
            assertNotNull(text);
            assertTrue("unbroken words must wrap", text.getLineCount() > 1);
            assertTrue("real glyph widths are required", holder.text.getPaint().measureText("Synthetic") > 0);
            for (int line = 0; line < text.getLineCount(); line++) {
                assertTrue("visible glyphs must stay inside the text view", text.getLineMax(line) <= text.getWidth() + 1);
            }
            assertEquals(body.length(), text.getLineEnd(text.getLineCount() - 1));
            assertEquals(0, text.getEllipsisCount(text.getLineCount() - 1));
            assertTrue(holder.text.getHeight() >= text.getHeight());
            assertTrue(holder.time.getBottom() <= holder.bubble.getHeight() - holder.bubble.getPaddingBottom());
        }
    }

    @Test @GraphicsMode(GraphicsMode.Mode.NATIVE)
    public void incomingTextKeepsAvatarGutterAndTimestampInsideBubble() {
        adapter.replaceAll(Collections.singletonList(message(false, 1, repeat("Длинный текст ", 50))));
        ChatMessagesAdapter.Holder holder = bind(0, 280, 1.5f);
        assertInsideRow(holder, 280);
        assertTrue(holder.avatar.getRight() <= holder.bubble.getLeft());
        // Coffee ChatMessageHolder: в личной переписке фото отправителя не показывается.
        assertEquals(View.GONE, holder.avatar.getVisibility());
        assertTrue(holder.text.getLayout().getLineCount() > 1);
    }

    @Test @GraphicsMode(GraphicsMode.Mode.NATIVE)
    public void groupChatShowsTheSenderPhotoOnTheFirstRowOfAGroup() {
        ChatMessagesAdapter group = groupAdapter(images, authorClicks);
        group.replaceAll(Arrays.asList(message(false, 1, "Первое"), message(false, 2, "Второе")));
        ChatMessagesAdapter.Holder first = bind(group, 0, 320);
        assertEquals(View.VISIBLE, first.avatar.getVisibility());
        assertNotNull(first.avatar.getDrawable());
        assertTrue(first.avatar.performClick());
        assertEquals(Collections.singletonList(42L), authorClicks);
        ChatMessagesAdapter.Holder second = bind(group, 1, 320);
        assertEquals(View.INVISIBLE, second.avatar.getVisibility());
        assertFalse(second.avatar.performClick());
    }

    private static ChatMessagesAdapter groupAdapter(ChatMessagesAdapter.Images images, List<Long> clicks) {
        return new ChatMessagesAdapter(new ChatMessagesAdapter.Callback() {
            @Override public void onAuthorClicked(long fromId) { clicks.add(fromId); }
            @Override public void onAttachmentClicked(ChatAttachment attachment) { }
        }, images, 2_000_000_007L);
    }

    private ChatMessagesAdapter.Holder bind(ChatMessagesAdapter source, int position, int widthDp) {
        Context context = new ContextThemeWrapper(RuntimeEnvironment.getApplication(), R.style.Theme_VKTea);
        ChatMessagesAdapter.Holder holder = source.onCreateViewHolder(new FrameLayout(context), source.getItemViewType(position));
        source.onBindViewHolder(holder, position);
        measure(holder.itemView, widthDp);
        return holder;
    }

    @Test public void portraitAndWidePreviewsPreserveActualAspectAndBoundWidth() {
        for (boolean out : new boolean[]{false, true}) {
            for (int width : new int[]{280, 320, 380, 640}) {
                for (int[] size : new int[][]{{900, 1600}, {1600, 900}, {900, 4800}}) {
                    ChatAttachment photo = attachment("photo", "Фото", "synthetic-preview", size[0], size[1], 0);
                    adapter.replaceAll(Collections.singletonList(message(out, 1, "", photo)));
                    ChatMessagesAdapter.Holder holder = bind(0, width, 1.5f);
                    ChatMediaPreview preview = holder.itemView.findViewById(R.id.chat_attachment_media);
                    assertNotNull(preview);
                    double expected = (double) size[1] / size[0];
                    assertEquals(expected, (double) preview.getHeight() / preview.getWidth(), .04);
                    assertTrue(preview.getWidth() <= dp(preview.getContext(), 280));
                    assertTrue(preview.getHeight() <= dp(preview.getContext(), 420));
                    assertInsideRow(holder, width);
                    assertTrue(preview.getRight() <= ((View) preview.getParent()).getWidth());
                }
            }
        }
    }

    @Test public void mediaWidthFollowsUsableRowRatherThanGlobalScreenWidth() {
        adapter.replaceAll(Collections.singletonList(message(true, 1, "",
                attachment("photo", "Фото", "synthetic-preview", 1200, 800, 0))));
        ChatMessagesAdapter.Holder holder = bind(0, 380, 1f);
        View preview = holder.itemView.findViewById(R.id.chat_attachment_media);
        assertEquals(dp(preview.getContext(), 380) * .57, preview.getWidth(), dp(preview.getContext(), 2));
        int previousWidth = preview.getWidth();
        measure(holder.itemView, 280);
        assertTrue(preview.getWidth() < previousWidth);
        assertInsideRow(holder, 280);
    }

    @Test @GraphicsMode(GraphicsMode.Mode.NATIVE)
    public void photoOnlyBubbleFitsPreviewAndPaddingAlsoAfterRecyclingLongText() {
        ChatAttachment portrait = attachment("photo", "Фото", "synthetic-preview", 720, 1280, 0);
        for (boolean out : new boolean[]{false, true}) {
            for (int width : new int[]{280, 320, 380, 640}) {
                for (float fontScale : new float[]{1f, 1.5f}) {
                    adapter.replaceAll(Collections.singletonList(message(out, 1, "", portrait)));
                    ChatMessagesAdapter.Holder holder = bind(0, width, fontScale);
                    assertTightPhotoBubble(holder);
                    adapter.replaceAll(Collections.singletonList(message(out, 2,
                            repeat("Long text forces the widest permitted bubble. ", 15))));
                    adapter.onBindViewHolder(holder, 0);
                    measure(holder.itemView, width);
                    adapter.replaceAll(Collections.singletonList(message(out, 3, "", portrait)));
                    adapter.onBindViewHolder(holder, 0);
                    measure(holder.itemView, width);
                    assertTightPhotoBubble(holder);
                    assertInsideRow(holder, width);
                }
            }
        }
    }

    @Test public void everyAttachmentHasContentAndOnlySupportedViewerActionsAreClickable() {
        ChatAttachment video = attachment("video", "Synthetic film", "synthetic-preview", 1280, 720, 125);
        ChatAttachment doc = attachment("doc", "report.pdf", "", 0, 0, 0);
        ChatAttachment audio = attachment("audio_message", "Вложение", "", 0, 0, 30);
        ChatAttachment unknown = attachment("future_type", "Unsupported attachment", "", 0, 0, 0);
        adapter.replaceAll(Collections.singletonList(message(true, 1, "", video, doc, audio, unknown)));
        ChatMessagesAdapter.Holder holder = bind(0, 280, 1.5f);
        assertEquals(4, holder.attachments.getChildCount());
        assertEquals(View.VISIBLE, holder.itemView.findViewById(R.id.chat_attachment_play).getVisibility());
        assertEquals("2:05", ((TextView) holder.itemView.findViewById(R.id.chat_attachment_duration)).getText().toString());
        for (int i = 0; i < holder.attachments.getChildCount(); i++) {
            View child = holder.attachments.getChildAt(i);
            assertTrue(child.getHeight() > 0);
            if (i > 0) assertTrue(((TextView) child.findViewById(R.id.chat_attachment_title)).length() > 0);
            assertEquals(i == 0 || i == 2, child.performClick());
        }
        assertEquals(Arrays.asList(video, audio), clicked);
        assertEquals(View.GONE, holder.text.getVisibility());
        assertInsideRow(holder, 280);
    }

    @Test public void sharedPostDisplaysAllPhotosAndEachOpensItsOwnTarget() {
        ChatAttachment wide = attachment("photo", "Фото", "https://images.invalid/wide", 1200, 600, 0);
        ChatAttachment tall = attachment("photo", "Фото", "https://images.invalid/tall", 500, 1000, 0);
        ChatAttachment wall = new ChatAttachment("wall", "Запись на стене", "Synthetic post", wide.previewUrl,
                "https://vk.com/wall-3_99", 1200, 600, 0, 99, -3, "", null, null, "", Arrays.asList(wide, tall));
        adapter.replaceAll(Collections.singletonList(message(false, 1, "", wall)));
        ChatMessagesAdapter.Holder holder = bind(0, 320, 1f);
        assertEquals(3, holder.attachments.getChildCount());
        assertTrue(holder.attachments.getChildAt(0).performClick());
        assertTrue(holder.attachments.getChildAt(1).performClick());
        assertTrue(holder.attachments.getChildAt(2).performClick());
        assertEquals(Arrays.asList(wall, wide, tall), clicked);
        ChatMediaPreview wideView = holder.attachments.getChildAt(1).findViewById(R.id.chat_attachment_media);
        ChatMediaPreview tallView = holder.attachments.getChildAt(2).findViewById(R.id.chat_attachment_media);
        assertTrue(wideView.getWidth() > wideView.getHeight());
        assertTrue(tallView.getHeight() > tallView.getWidth());
        assertInsideRow(holder, 320);
    }

    @Test public void largeSharedPhotoSetLimitsViewsAndOpensTheRemainder() {
        List<ChatAttachment> photos = new ArrayList<>();
        for (int i = 0; i < 10; i++) photos.add(attachment("photo", "Фото", "https://images.invalid/" + i, 100, 100, 0));
        ChatAttachment wall = new ChatAttachment("wall", "Запись на стене", "", "", "https://vk.com/wall-3_99",
                0, 0, 0, 99, -3, "", null, null, "", photos);
        adapter.replaceAll(Collections.singletonList(message(false, 1, "", wall)));
        ChatMessagesAdapter.Holder holder = bind(0, 320, 1f);
        assertEquals(8, holder.attachments.getChildCount());
        TextView more = (TextView) holder.attachments.getChildAt(7);
        assertEquals("Ещё фото: 4", more.getText().toString());
        assertTrue(more.performClick());
        assertEquals(photos.get(6), clicked.get(clicked.size() - 1));
    }

    @Test public void musicIsDisplayedAsPlayableTrackInsteadOfFile() {
        ChatAttachment music = new ChatAttachment("audio", "Synthetic song", "Synthetic artist · 2:05", "",
                "https://audio.invalid/track", 0, 0, 125, 22, -9, "synthetic_key");
        ChatAttachment unavailable = new ChatAttachment("audio", "Unavailable", "", "",
                "", 0, 0, 0, 0, 0, "");
        for (boolean outgoing : new boolean[]{false, true}) {
            adapter.replaceAll(Collections.singletonList(message(outgoing, 1, "", music, unavailable)));
            ChatMessagesAdapter.Holder holder = bind(0, 280, 1.5f);
            View row = holder.attachments.getChildAt(0);
            assertNotNull(row.findViewById(R.id.chat_audio_play_icon));
            assertEquals("Synthetic song", ((TextView) row.findViewById(R.id.chat_attachment_title)).getText().toString());
            assertEquals("Synthetic artist · 2:05", ((TextView) row.findViewById(R.id.chat_attachment_subtitle)).getText().toString());
            assertTrue(row.getContentDescription().toString().contains("Воспроизвести"));
            assertTrue(row.performClick());
            assertFalse(row.performLongClick());
            assertEquals(music, clicked.get(clicked.size() - 1));
            assertFalse(holder.attachments.getChildAt(1).performClick());
            assertInsideRow(holder, 280);
        }
    }

    @Test public void voiceIsDisplayedAsPlayableAudioAndRecyclingRestoresDocumentAppearance() {
        ChatAttachment voice = new ChatAttachment("audio_message", "Голосовое сообщение", "0:17", "",
                "https://example.invalid/voice.ogg", 0, 0, 17, 1, 42, "");
        ChatAttachment document = new ChatAttachment("doc", "ordinary.ogg", "OGG", "",
                "https://example.invalid/ordinary.ogg", 0, 0, 0, 2, 42, "");
        for (boolean outgoing : new boolean[]{false, true}) {
            adapter.replaceAll(Collections.singletonList(message(outgoing, 1, "", voice)));
            ChatMessagesAdapter.Holder holder = bind(0, 280, 1.5f);
            View voiceRow = holder.attachments.getChildAt(0);
            assertNotNull(voiceRow.findViewById(R.id.chat_voice_play_icon));
            assertEquals("Голосовое сообщение", ((TextView) voiceRow.findViewById(R.id.chat_attachment_title)).getText().toString());
            assertEquals("0:17", ((TextView) voiceRow.findViewById(R.id.chat_attachment_subtitle)).getText().toString());
            assertTrue(voiceRow.getContentDescription().toString().contains("0:17"));
            assertTrue(voiceRow.performClick());
            assertEquals(voice, clicked.get(clicked.size() - 1));
            assertInsideRow(holder, 280);
            adapter.replaceAll(Collections.singletonList(message(outgoing, 2, "", document)));
            adapter.onBindViewHolder(holder, 0);
            measure(holder.itemView, 280);
            assertNull(holder.itemView.findViewById(R.id.chat_voice_play_icon));
            assertTrue(((TextView) holder.itemView.findViewById(R.id.chat_attachment_title)).getText().toString().contains("ordinary.ogg"));
            assertInsideRow(holder, 280);
        }
    }

    @Test public void voiceProgressUpdatesInPlaceAndSurvivesRebindingWithSameIdentity() {
        ChatAttachment voice = new ChatAttachment("audio_message", "Голосовое сообщение", "", "",
                "", 0, 0, 20, 1, 42, "", null, new int[]{0, 5, 31, 10});
        adapter.replaceAll(Collections.singletonList(message(true, 1, "", voice)));
        ChatMessagesAdapter.Holder holder = bind(0, 320, 1f);
        View original = holder.attachments.getChildAt(0);
        SeekBar progress = original.findViewById(R.id.chat_voice_progress);
        assertTrue(original.performClick()); // Refresh by document identity works without an old URL.
        assertFalse(progress.isEnabled());
        adapter.setVoicePlayback(voice, true, 5000, 20000);
        assertSame(original, holder.attachments.getChildAt(0));
        assertTrue(progress.isEnabled());
        assertEquals(250, progress.getProgress());
        assertEquals("0:05 / 0:20", ((TextView) original.findViewById(R.id.chat_attachment_subtitle)).getText().toString());
        assertTrue(original.getContentDescription().toString().contains("Приостановить"));

        ChatAttachment refreshed = new ChatAttachment("audio_message", "Голосовое сообщение", "", "",
                "https://example.invalid/fresh.ogg", 0, 0, 20, 1, 42, "");
        adapter.replaceAll(Collections.singletonList(message(true, 1, "", refreshed)));
        adapter.onBindViewHolder(holder, 0);
        View rebound = holder.attachments.getChildAt(0);
        assertEquals(250, ((SeekBar) rebound.findViewById(R.id.chat_voice_progress)).getProgress());
        adapter.setVoicePlayback(null, false, 0, 0);
        assertEquals(0, ((SeekBar) rebound.findViewById(R.id.chat_voice_progress)).getProgress());
        assertFalse(((SeekBar) rebound.findViewById(R.id.chat_voice_progress)).isEnabled());
        assertEquals("0:20", ((TextView) rebound.findViewById(R.id.chat_attachment_subtitle)).getText().toString());
        adapter.onViewRecycled(holder);
        adapter.setVoicePlayback(refreshed, true, 5000, 20000);
        assertEquals(0, holder.attachments.getChildCount());
    }

    @Test public void avatarLoadsCarryTheSenderSoTheCacheFollowsThePerson() {
        ChatMessage media = new ChatMessage(1, false, 42, "Synthetic author", "synthetic-avatar", "",
                time(), Collections.singletonList(attachment("photo", "Фото", "synthetic-preview", 0, 0, 0)));
        ChatMessagesAdapter group = groupAdapter(images, authorClicks);
        group.replaceAll(Collections.singletonList(media));
        bind(group, 0, 320);
        assertEquals(42L, images.lastAvatarId);
    }

    @Test public void rebindingClearsOldAttachmentsAvatarAndPendingSizeCallback() {
        ChatAttachment photo = attachment("photo", "Фото", "synthetic-preview", 0, 0, 0);
        ChatMessage media = new ChatMessage(1, false, 42, "Synthetic author", "synthetic-avatar", "",
                time(), Collections.singletonList(photo));
        adapter.replaceAll(Collections.singletonList(media));
        ChatMessagesAdapter.Holder holder = bind(0, 320, 1f);
        ChatMediaPreview oldPreview = holder.itemView.findViewById(R.id.chat_attachment_media);
        ChatMessagesAdapter.ImageSize deferredSize = images.lastSize;
        ImageView oldImage = holder.itemView.findViewById(R.id.chat_attachment_image);
        int oldHeight = oldPreview.getHeight();
        adapter.replaceAll(Collections.singletonList(message(false, 2, "Replacement text")));
        adapter.onBindViewHolder(holder, 0);
        measure(holder.itemView, 320);
        assertTrue(images.cleared.contains(oldImage));
        assertTrue(images.cleared.contains(holder.avatar));
        assertEquals(0, holder.attachments.getChildCount());
        assertEquals(View.GONE, holder.attachments.getVisibility());
        assertEquals("Replacement text", holder.text.getText().toString());
        // В личной переписке аватар скрыт, поэтому после перерисовки он остаётся пустым.
        assertNull(holder.avatar.getDrawable());
        assertEquals(View.GONE, holder.avatar.getVisibility());
        assertNotNull(deferredSize);
        deferredSize.onSize(100, 1000);
        oldPreview.measure(View.MeasureSpec.makeMeasureSpec(dp(oldPreview.getContext(), 320), View.MeasureSpec.AT_MOST),
                View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED));
        assertEquals(oldHeight, oldPreview.getMeasuredHeight());
        adapter.onViewRecycled(holder);
        assertEquals(0, holder.text.length());
        assertEquals(0, holder.time.length());
    }

    @Test public void outgoingMessagesGroupAndAddingUpdatesPreviousTail() {
        adapter.replaceAll(Arrays.asList(message(true, 1, "One"), message(true, 2, "Two"), message(true, 3, "Three")));
        assertEquals(ChatMessagesAdapter.TOP, adapter.groupAt(0));
        assertEquals(ChatMessagesAdapter.MIDDLE, adapter.groupAt(1));
        assertEquals(ChatMessagesAdapter.BOTTOM, adapter.groupAt(2));
        List<Integer> changed = new ArrayList<>();
        adapter.registerAdapterDataObserver(new RecyclerView.AdapterDataObserver() {
            @Override public void onItemRangeChanged(int start, int count) { changed.add(start); }
        });
        adapter.add(message(true, 4, "Four"));
        assertEquals(Collections.singletonList(2), changed);
        assertEquals(ChatMessagesAdapter.MIDDLE, adapter.groupAt(2));
        assertEquals(ChatMessagesAdapter.BOTTOM, adapter.groupAt(3));
        assertEquals(View.GONE, bind(1, 320, 1f).date.getVisibility());
    }

    @Test public void differentSendersAndDaysSplitGroupsAndDateMarkers() {
        ChatMessage first = message(false, 1, "First");
        ChatMessage other = new ChatMessage(2, false, 99, "Other", "", "Second", time() + 1, Collections.emptyList());
        ChatMessage nextDay = new ChatMessage(3, false, 99, "Other", "", "Third", time() + 86400, Collections.emptyList());
        adapter.replaceAll(Arrays.asList(first, other, nextDay));
        for (int i = 0; i < 3; i++) assertEquals(ChatMessagesAdapter.SINGLE, adapter.groupAt(i));
        assertEquals(View.VISIBLE, bind(0, 320, 1f).date.getVisibility());
        assertEquals(View.GONE, bind(1, 320, 1f).date.getVisibility());
        assertEquals(View.VISIBLE, bind(2, 320, 1f).date.getVisibility());
    }

    @Test public void emptyMessageAndUnavailablePhotoUseReadableFallback() {
        adapter.replaceAll(Collections.singletonList(message(true, 1, "")));
        ChatMessagesAdapter.Holder holder = bind(0, 280, 1.5f);
        assertEquals(View.VISIBLE, holder.text.getVisibility());
        assertTrue(holder.text.length() > 0);
        adapter.replaceAll(Collections.singletonList(message(true, 2, "", attachment("photo", "Фото", "", 0, 0, 0))));
        adapter.onBindViewHolder(holder, 0);
        measure(holder.itemView, 280);
        assertEquals(1, holder.attachments.getChildCount());
        assertTrue(((TextView) holder.itemView.findViewById(R.id.chat_attachment_title)).length() > 0);
        assertNull(holder.itemView.findViewById(R.id.chat_attachment_media));
    }

    private ChatMessagesAdapter.Holder bind(int position, int width, float fontScale) {
        Configuration configuration = new Configuration(RuntimeEnvironment.getApplication().getResources().getConfiguration());
        configuration.fontScale = fontScale;
        Context context = new ContextThemeWrapper(RuntimeEnvironment.getApplication().createConfigurationContext(configuration), R.style.Theme_VKTea);
        ChatMessagesAdapter.Holder holder = adapter.onCreateViewHolder(new FrameLayout(context), adapter.getItemViewType(position));
        adapter.onBindViewHolder(holder, position);
        measure(holder.itemView, width);
        return holder;
    }

    @Test public void senderAvatarOpensTheAuthorProfileLikeInCoffee() {
        Context context = new ContextThemeWrapper(RuntimeEnvironment.getApplication(), R.style.Theme_VKTea);
        // Coffee: в беседе фото стоит у первой строки группы, в личной переписке его нет.
        ChatMessagesAdapter group = groupAdapter(images, authorClicks);
        ChatMessagesAdapter.Holder holder = group.onCreateViewHolder(new FrameLayout(context), 0);
        group.replaceAll(Arrays.asList(message(false, 7, "Первое"), message(false, 8, "Второе")));
        group.onBindViewHolder(holder, 0);
        assertEquals(View.VISIBLE, holder.avatar.getVisibility());
        assertTrue(holder.avatar.performClick());
        assertEquals(Collections.singletonList(42L), authorClicks);
        group.onBindViewHolder(holder, 1);
        assertFalse(holder.avatar.performClick());
        assertEquals(Collections.singletonList(42L), authorClicks);
        ChatMessagesAdapter.Holder direct = adapter.onCreateViewHolder(new FrameLayout(context), 0);
        adapter.replaceAll(Collections.singletonList(message(false, 7, "Первое")));
        adapter.onBindViewHolder(direct, 0);
        assertEquals(View.GONE, direct.avatar.getVisibility());
    }

    private static void measure(View view, int widthDp) {
        view.measure(View.MeasureSpec.makeMeasureSpec(dp(view.getContext(), widthDp), View.MeasureSpec.EXACTLY),
                View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED));
        view.layout(0, 0, view.getMeasuredWidth(), view.getMeasuredHeight());
    }

    private static void assertInsideRow(ChatMessagesAdapter.Holder holder, int widthDp) {
        assertEquals(dp(holder.itemView.getContext(), widthDp), holder.itemView.getWidth());
        assertTrue(holder.bubble.getLeft() >= 0);
        assertTrue(holder.bubble.getRight() <= holder.row.getWidth());
        assertTrue(holder.time.getLeft() >= holder.bubble.getPaddingLeft());
        assertTrue(holder.time.getRight() <= holder.bubble.getWidth() - holder.bubble.getPaddingRight());
    }

    private static void assertTightPhotoBubble(ChatMessagesAdapter.Holder holder) {
        View preview = holder.itemView.findViewById(R.id.chat_attachment_media);
        assertEquals(View.GONE, holder.text.getVisibility());
        int expected = preview.getWidth() + holder.bubble.getPaddingLeft() + holder.bubble.getPaddingRight();
        assertEquals("photo-only bubble must have no extra gutter", expected,
                holder.bubble.getWidth(), dp(holder.bubble.getContext(), 1));
    }

    private static int dp(Context context, int value) { return Math.round(context.getResources().getDisplayMetrics().density * value); }
    private static String repeat(String value, int count) { return String.join("", Collections.nCopies(count, value)); }
    private static long time() {
        Calendar calendar = Calendar.getInstance();
        calendar.clear();
        calendar.set(2026, Calendar.OCTOBER, 23, 12, 0);
        return calendar.getTimeInMillis() / 1000L;
    }
    private static ChatMessage message(boolean out, long id, String body, ChatAttachment... attachments) {
        return new ChatMessage(id, out, 42, "Synthetic author", "", body, time() + id, Arrays.asList(attachments));
    }
    private static ChatAttachment attachment(String type, String title, String preview, int width, int height, int duration) {
        return new ChatAttachment(type, title, "", preview, "", width, height, duration, 1, 42, "");
    }
    private static final class FakeImages implements ChatMessagesAdapter.Images {
        final List<ImageView> cleared = new ArrayList<>();
        ChatMessagesAdapter.ImageSize lastSize;
        long lastAvatarId = -1;
        @Override public void load(ImageView target, String url, boolean circle, ChatMessagesAdapter.ImageSize size) {
            if (size != null) lastSize = size;
            target.setImageResource(circle ? R.drawable.chat_avatar_placeholder : R.drawable.chat_attachment_placeholder);
        }
        @Override public void load(ImageView target, long id, String url, boolean circle, ChatMessagesAdapter.ImageSize size) {
            if (circle) lastAvatarId = id;
            load(target, url, circle, size);
        }
        @Override public void loadSticker(ImageView target, String url, ChatMessagesAdapter.ImageSize size) {
            if (size != null) lastSize = size;
            target.setImageDrawable(null);
        }
        @Override public void clear(ImageView target) { cleared.add(target); target.setImageDrawable(null); }
    }
}
