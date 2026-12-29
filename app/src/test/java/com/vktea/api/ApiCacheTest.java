package com.vktea.api;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNull;

import org.junit.Before;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;

public class ApiCacheTest {
    @Rule public TemporaryFolder temporary = new TemporaryFolder();
    private final MutableClock clock = new MutableClock();
    private File dir;
    private ApiCache cache;

    @Before public void open() {
        dir = new File(temporary.getRoot(), "api_cache");
        cache = ApiCache.open(dir, clock);
    }

    @Test public void aFreshAnswerIsServedAgain() {
        cache.put("users.get", "user_ids=1", "42", "{\"response\":[{\"id\":1}]}");
        clock.now += 299_000;
        assertEquals("{\"response\":[{\"id\":1}]}", cache.get("users.get", "user_ids=1", "42"));
    }

    @Test public void anExpiredAnswerIsDropped() {
        cache.put("users.get", "user_ids=1", "42", "{}");
        clock.now += 301_000;
        assertNull(cache.get("users.get", "user_ids=1", "42"));
        assertEquals("Просроченный файл удаляется", 0, files().length);
    }

    @Test public void onlyListedMethodsAreStored() {
        for (String method : new String[]{"messages.getHistory", "likes.add", "friends.delete",
                "wall.post", "messages.send", "account.registerDevice"}) {
            assertEquals(method, -1, ApiCache.ttl(method));
            cache.put(method, "a=1", "42", "{}");
            assertNull(method, cache.get(method, "a=1", "42"));
        }
        assertEquals(30, ApiCache.ttl("newsfeed.get"));
        assertEquals(86400, ApiCache.ttl("utils.resolveScreenName"));
        assertEquals(0, files().length);
    }

    @Test public void parametersAndAccountSeparateEntries() {
        cache.put("wall.get", "owner_id=1", "42", "{\"response\":{\"id\":1}}");
        assertEquals("{\"response\":{\"id\":1}}", cache.get("wall.get", "owner_id=1", "42"));
        assertNull("Другой владелец", cache.get("wall.get", "owner_id=2", "42"));
        assertNull("Другой аккаунт", cache.get("wall.get", "owner_id=1", "7"));
        cache.put("wall.get", "owner_id=1", null, "{\"response\":{\"id\":0}}");
        assertEquals("Параметры без значения не создают лишних записей", "{\"response\":{\"id\":0}}",
                cache.get("wall.get", "owner_id=1", ""));
    }

    @Test public void aDamagedFileIsDiscarded() throws IOException {
        cache.put("groups.getById", "group_ids=1", "42", "{}");
        File stored = files()[0];
        Files.write(stored.toPath(), "not a timestamp".getBytes(StandardCharsets.UTF_8));
        assertNull(cache.get("groups.getById", "group_ids=1", "42"));
        assertEquals(0, files().length);
    }

    @Test public void theOldestAnswersGoFirstWhenTheFolderGrows() {
        ApiCache small = new ApiCache(dir, clock, 300, 230);
        small.put("photos.get", "a=1", "42", pad(100));
        clock.now += 1_000;
        small.put("photos.get", "a=2", "42", pad(100));
        clock.now += 1_000;
        small.put("photos.get", "a=3", "42", pad(100));
        clock.now += 1_000;
        small.put("photos.get", "a=4", "42", pad(100));
        assertEquals(2, files().length);
        assertNull("Самый старый ушёл", small.get("photos.get", "a=1", "42"));
        assertEquals("Последний остался", pad(100), small.get("photos.get", "a=4", "42"));
    }

    @Test public void aReadingRefreshesTheEntry() {
        ApiCache small = new ApiCache(dir, clock, 300, 230);
        small.put("photos.get", "a=1", "42", pad(100));
        clock.now += 1_000;
        small.put("photos.get", "a=2", "42", pad(100));
        clock.now += 1_000;
        assertEquals("Чтение продлевает жизнь записи", pad(100), small.get("photos.get", "a=1", "42"));
        clock.now += 1_000;
        small.put("photos.get", "a=3", "42", pad(100));
        assertNull("Уходит давно не читанное", small.get("photos.get", "a=2", "42"));
        assertEquals(pad(100), small.get("photos.get", "a=1", "42"));
    }

    @Test public void clearRemovesEverything() {
        cache.put("users.get", "user_ids=1", "42", "{}");
        cache.put("video.get", "videos=1_1", "42", "{}");
        cache.clear();
        assertEquals(0, files().length);
        assertNull(cache.get("users.get", "user_ids=1", "42"));
    }

    private File[] files() {
        File[] listed = dir.listFiles();
        return listed == null ? new File[0] : listed;
    }

    private static String pad(int size) {
        StringBuilder result = new StringBuilder(size);
        while (result.length() < size) result.append('x');
        return result.toString();
    }

    static final class MutableClock extends Clock {
        long now = 1_700_000_000_000L;
        @Override public ZoneId getZone() { return ZoneOffset.UTC; }
        @Override public Clock withZone(ZoneId zone) { return this; }
        @Override public Instant instant() { return Instant.ofEpochMilli(now); }
        @Override public long millis() { return now; }
    }
}
