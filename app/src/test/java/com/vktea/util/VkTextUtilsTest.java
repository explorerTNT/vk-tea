package com.vktea.util;

import static org.junit.Assert.assertEquals;

import android.text.Spanned;
import android.text.style.ClickableSpan;

import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;

import java.util.ArrayList;
import java.util.List;

/** Ссылки в тексте записи: знаки препинания остаются в предложении, обёртки показывают свой адрес. */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 28)
public class VkTextUtilsTest {
    private final List<String> clicked = new ArrayList<>();

    private Spanned parse(String text) {
        clicked.clear();
        return (Spanned) VkTextUtils.parse(text, 0xFF0000FF, clicked::add);
    }

    private static String text(Spanned parsed, ClickableSpan span) {
        return parsed.subSequence(parsed.getSpanStart(span), parsed.getSpanEnd(span)).toString();
    }

    /** getSpans возвращает ссылки в порядке, обратном вставке, поэтому расставляем их по тексту. */
    private static ClickableSpan[] spans(Spanned parsed) {
        ClickableSpan[] found = parsed.getSpans(0, parsed.length(), ClickableSpan.class);
        java.util.Arrays.sort(found, (a, b) -> Integer.compare(parsed.getSpanStart(a), parsed.getSpanStart(b)));
        return found;
    }

    @Test public void sentencePunctuationStaysOutsideTheLink() {
        Spanned parsed = parse("Смотри https://habr.com/ru/post/123/.");
        ClickableSpan[] spans = spans(parsed);
        assertEquals(1, spans.length);
        assertEquals("https://habr.com/ru/post/123/", text(parsed, spans[0]));
        assertEquals("Смотри https://habr.com/ru/post/123/.", parsed.toString());
        spans[0].onClick(null);
        assertEquals("https://habr.com/ru/post/123/", clicked.get(0));
    }

    @Test public void aBareDomainGetsTheScheme() {
        Spanned parsed = parse("заходи на example.com потом");
        ClickableSpan[] spans = spans(parsed);
        assertEquals(1, spans.length);
        assertEquals("example.com", text(parsed, spans[0]));
        spans[0].onClick(null);
        assertEquals("https://example.com", clicked.get(0));
    }

    @Test public void aTitleAndAddressPairLinksOnlyTheAddress() {
        String raw = "example.org/news/2026/...|https://example.org/news/2026/12/29/modder.html";
        Spanned parsed = parse(raw);
        ClickableSpan[] spans = spans(parsed);
        assertEquals(1, spans.length);
        assertEquals("https://example.org/news/2026/12/29/modder.html", text(parsed, spans[0]));
        assertEquals(raw, parsed.toString());
        spans[0].onClick(null);
        assertEquals(java.util.Collections.singletonList("https://example.org/news/2026/12/29/modder.html"), clicked);
    }

    @Test public void aVkLinkShowsItsTitleAndOpensItsAddress() {
        Spanned parsed = parse("[https://example.org/news/2026/12/29/modder.html|example.org/news/2026/...]");
        ClickableSpan[] spans = spans(parsed);
        assertEquals(1, spans.length);
        assertEquals("example.org/news/2026/...", parsed.toString());
        spans[0].onClick(null);
        assertEquals(java.util.Collections.singletonList("https://example.org/news/2026/12/29/modder.html"), clicked);
    }

    @Test public void aHiddenAddressLinkShowsTheCaptionAndOpensTheRealAddress() {
        // VK подменяет адрес служебной меткой, настоящий адрес стоит в конце заголовка.
        Spanned parsed = parse("[#alias|example.org/news/2026/...|https://example.org/news/2026/12/29/modder.html]");
        ClickableSpan[] spans = spans(parsed);
        assertEquals(1, spans.length);
        assertEquals("example.org/news/2026/...", parsed.toString());
        spans[0].onClick(null);
        assertEquals(java.util.Collections.singletonList("https://example.org/news/2026/12/29/modder.html"), clicked);
    }

    @Test public void aHashtagLinkOpensTheTagSearch() {
        Spanned parsed = parse("[#чай|Наш чай]");
        ClickableSpan[] spans = spans(parsed);
        assertEquals(1, spans.length);
        assertEquals("Наш чай", parsed.toString());
        spans[0].onClick(null);
        assertEquals(java.util.Collections.singletonList(
                "https://vk.com/search?c[q]=" + android.net.Uri.encode("#чай") + "&c[section]=statuses"), clicked);
    }

    @Test public void twoLinksInOneTextKeepTheirPlaces() {
        Spanned parsed = parse("https://a.com/x., https://b.org/y!");
        ClickableSpan[] spans = spans(parsed);
        assertEquals(2, spans.length);
        assertEquals("https://a.com/x", text(parsed, spans[0]));
        assertEquals("https://b.org/y", text(parsed, spans[1]));
        assertEquals("https://a.com/x., https://b.org/y!", parsed.toString());
    }

    @Test public void awayWrappersShowTheTargetAddress() {
        String wrapped = "https://vk.com/away.php?to=https%3A%2F%2Fhabr.com%2Ffoo%2Fbar%3Fa%3D1&post=1";
        Spanned parsed = parse("вот " + wrapped);
        ClickableSpan[] spans = spans(parsed);
        assertEquals(1, spans.length);
        assertEquals("https://habr.com/foo/bar?a=1", text(parsed, spans[0]));
        assertEquals("вот https://habr.com/foo/bar?a=1", parsed.toString());
        spans[0].onClick(null);
        assertEquals(wrapped, clicked.get(0));
    }

    @Test public void vkLinksHashtagsAndMentionsBecomeLinks() {
        Spanned parsed = parse("[id1|Иван], смотри #чай от @ivan.p");
        ClickableSpan[] spans = spans(parsed);
        assertEquals(3, spans.length);
        assertEquals("Иван", text(parsed, spans[0]));
        assertEquals("#чай", text(parsed, spans[1]));
        assertEquals("@ivan.p", text(parsed, spans[2]));
        for (ClickableSpan span : spans) span.onClick(null);
        assertEquals("id1", clicked.get(0));
        // Хэштег уходит в адрес поиска в закодированном виде, вместе с решёткой.
        assertEquals("https://vk.com/search?c[q]=" + android.net.Uri.encode("#чай") + "&c[section]=statuses", clicked.get(1));
        assertEquals("https://vk.com/ivan.p", clicked.get(2));
    }
}
