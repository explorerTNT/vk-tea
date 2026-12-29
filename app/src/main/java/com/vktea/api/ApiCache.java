package com.vktea.api;

import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Clock;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

/**
 * Кеш ответов только для чтения: экземпляры экранов пересоздаются при повороте и смене темы
 * и снова просят то же самое. VK не отдаёт ETag, поэтому годность ответа измеряется временем.
 * Кешируются лишь методы из списка {@link #ttl(String)}: многое в VK меняется через GET-запрос.
 */
final class ApiCache {
    private static final long MIRROR_BYTES = 64L * 1024 * 1024;
    private static final long KEEP_BYTES = 40L * 1024 * 1024;
    private static final long MAX_BODY_BYTES = 2L * 1024 * 1024;

    private final File dir;
    private final Clock clock;
    private final long limitBytes;
    private final long keepBytes;

    static ApiCache open(File dir, Clock clock) {
        return new ApiCache(dir, clock, MIRROR_BYTES, KEEP_BYTES);
    }

    ApiCache(File dir, Clock clock, long limitBytes, long keepBytes) {
        this.dir = dir;
        this.clock = clock;
        this.limitBytes = limitBytes;
        this.keepBytes = keepBytes;
    }

    /** @return срок годности ответа в секундах или -1, если метод кешировать нельзя. */
    static long ttl(String method) {
        if (method == null) return -1;
        switch (method) {
            case "newsfeed.get": return 30;
            case "newsfeed.getComments": return 20;
            case "newsfeed.getLists":
            case "newsfeed.getSuggestedSources": return 3600;
            case "wall.get": return 60;
            case "wall.getById": return 600;
            case "wall.getComments": return 20;
            case "users.get": return 300;
            case "users.search": return 60;
            case "users.getSubscriptions": return 300;
            case "users.getFollowers": return 60;
            case "groups.getById": return 300;
            case "groups.get":
            case "groups.getMembers":
            case "groups.search": return 120;
            case "photos.get":
            case "photos.getAll":
            case "photos.getUserPhotos": return 120;
            case "photos.getAlbums": return 600;
            case "video.get": return 120;
            case "video.search": return 60;
            case "stories.get": return 45;
            case "docs.get": return 120;
            case "friends.get": return 120;
            case "utils.resolveScreenName":
            case "database.getCountries":
            case "database.getCities":
            case "database.getCitiesById": return 86400;
            case "account.getCounters": return 15;
            case "fave.getUsers":
            case "fave.getPages": return 60;
            case "board.getTopics": return 60;
            case "board.getComments": return 20;
            default: return -1;
        }
    }

    /** @return тело свежего ответа или null. */
    synchronized String get(String method, String params, String account) {
        long ttl = ttl(method);
        if (ttl < 0) return null;
        File file = file(method, params, account);
        if (!file.isFile()) return null;
        try {
            byte[] raw = read(file, MAX_BODY_BYTES);
            int line = newline(raw);
            long saved = line > 0 ? Long.parseLong(new String(raw, 0, line, StandardCharsets.UTF_8).trim()) : -1;
            if (line <= 0 || saved < 0) {
                file.delete();
                return null;
            }
            long now = clock.millis();
            if (now - saved > ttl * 1000) {
                file.delete();
                return null;
            }
            file.setLastModified(now);
            return new String(raw, line + 1, raw.length - line - 1, StandardCharsets.UTF_8);
        } catch (IOException | NumberFormatException ignored) {
            file.delete();
            return null;
        }
    }

    synchronized void put(String method, String params, String account, String body) {
        if (ttl(method) < 0 || body == null || body.isEmpty()) return;
        byte[] raw = body.getBytes(StandardCharsets.UTF_8);
        if (raw.length > MAX_BODY_BYTES) return;
        if (!dir.isDirectory() && !dir.mkdirs()) return;
        File file = file(method, params, account);
        File temp = new File(dir, file.getName() + ".tmp" + Integer.toHexString(hashCode()));
        try {
            long now = clock.millis();
            try (FileOutputStream out = new FileOutputStream(temp)) {
                out.write(Long.toString(now).getBytes(StandardCharsets.UTF_8));
                out.write('\n');
                out.write(raw);
            }
            if (!temp.renameTo(file)) {
                file.delete();
                if (!temp.renameTo(file)) {
                    temp.delete();
                    return;
                }
            }
            file.setLastModified(now);
            trim();
        } catch (IOException ignored) {
            temp.delete();
        }
    }

    /** Удаляет всё; вызывается при выходе из аккаунта и из настроек. */
    synchronized void clear() {
        File[] files = dir.listFiles();
        if (files == null) return;
        for (File file : files) file.delete();
    }

    private void trim() {
        File[] files = dir.listFiles();
        if (files == null) return;
        long total = 0;
        List<File> entries = new ArrayList<>();
        for (File file : files) {
            if (!file.isFile()) continue;
            entries.add(file);
            total += file.length();
        }
        if (total <= limitBytes) return;
        // Старые записи уходят первыми: при каждом чтении время файла обновляется.
        entries.sort((a, b) -> Long.compare(a.lastModified(), b.lastModified()));
        for (File file : entries) {
            if (total <= keepBytes) break;
            long size = file.length();
            if (file.delete()) total -= size;
        }
    }

    private File file(String method, String params, String account) {
        String key = method + "\n" + (params == null ? "" : params) + "\n" + (account == null ? "" : account);
        return new File(dir, digest(key) + ".json");
    }

    static String digest(String key) {
        try {
            byte[] hash = MessageDigest.getInstance("SHA-256").digest(key.getBytes(StandardCharsets.UTF_8));
            StringBuilder result = new StringBuilder(hash.length * 2);
            for (byte value : hash) result.append(String.format("%02x", value));
            return result.toString();
        } catch (NoSuchAlgorithmException impossible) {
            throw new AssertionError("SHA-256 unavailable");
        }
    }

    private static int newline(byte[] raw) {
        for (int index = 0; index < raw.length; index++) if (raw[index] == '\n') return index;
        return -1;
    }

    private static byte[] read(File file, long max) throws IOException {
        long length = file.length();
        if (length <= 0 || length > max) throw new IOException("Unexpected cache file size");
        byte[] raw = new byte[(int) length];
        int filled = 0;
        try (InputStream in = new FileInputStream(file)) {
            int read;
            while (filled < raw.length && (read = in.read(raw, filled, raw.length - filled)) > 0) filled += read;
        }
        return filled == raw.length ? raw : Arrays.copyOf(raw, filled);
    }
}
