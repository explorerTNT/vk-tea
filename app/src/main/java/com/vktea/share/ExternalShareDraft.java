package com.vktea.share;

import android.content.ClipData;
import android.content.Context;
import android.content.Intent;
import android.content.pm.ProviderInfo;
import android.content.pm.PackageManager;
import android.net.Uri;
import android.os.Parcelable;
import android.os.Process;

import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.UUID;
import java.util.HashSet;

/** Untrusted external share. Copy on a worker while the incoming URI grant is still valid. */
public final class ExternalShareDraft {
    public static final int MAX_IMAGES = 10;
    public static final long MAX_IMAGE_BYTES = 20L * 1024 * 1024;
    private static final int MAX_TEXT_LENGTH = 65536;
    private static final long STALE_AFTER_MS = 24L * 60 * 60 * 1000;
    private static final String DIRECTORY_PREFIX = "external-share-";
    private static final Object CACHE_LOCK = new Object();
    private static final Set<String> ACTIVE_DIRECTORIES = new HashSet<>();

    public enum Error { UNSUPPORTED, INVALID_CONTENT, UNSUPPORTED_IMAGE, TOO_MANY_IMAGES, TOO_LARGE, UNAVAILABLE }

    public static final class ShareException extends Exception {
        private final Error code;
        private ShareException(Error code, String message) { super(message); this.code = code; }
        public Error code() { return code; }
    }

    private final String text;
    private final List<Uri> images;

    private ExternalShareDraft(String text, List<Uri> images) {
        this.text = text;
        this.images = Collections.unmodifiableList(new ArrayList<>(images));
    }

    /** Parse without reading any provider data or making network requests. */
    @SuppressWarnings("deprecation")
    public static ExternalShareDraft parse(Context context, Intent intent) throws ShareException {
        if (context == null || intent == null) throw error(Error.INVALID_CONTENT);
        String action = intent.getAction();
        boolean multiple = Intent.ACTION_SEND_MULTIPLE.equals(action);
        if (!multiple && !Intent.ACTION_SEND.equals(action)) throw error(Error.UNSUPPORTED);
        String type = intent.getType();
        type = type == null ? "" : type.toLowerCase(Locale.ROOT);
        boolean isImage = type.startsWith("image/");
        if (!isImage && !"text/plain".equals(type)) throw error(Error.UNSUPPORTED);
        try {
            CharSequence sharedText = intent.getCharSequenceExtra(Intent.EXTRA_TEXT);
            ClipData clip = intent.getClipData();
            if (!isImage && sharedText == null && clip != null && clip.getItemCount() > 0)
                sharedText = clip.getItemAt(0).getText();
            String text = sharedText == null ? "" : sharedText.toString();
            if (text.length() > MAX_TEXT_LENGTH) throw error(Error.INVALID_CONTENT);
            Set<Uri> found = new LinkedHashSet<>();
            if (isImage) {
                if (multiple) {
                    ArrayList<Parcelable> streams = intent.getParcelableArrayListExtra(Intent.EXTRA_STREAM);
                    if (streams != null) for (Parcelable stream : streams) add(context, found, stream);
                } else {
                    Parcelable stream = intent.getParcelableExtra(Intent.EXTRA_STREAM);
                    if (stream != null) add(context, found, stream);
                }
                if (clip != null) {
                    if (clip.getItemCount() > MAX_IMAGES) throw error(Error.TOO_MANY_IMAGES);
                    for (int i = 0; i < clip.getItemCount(); i++) {
                        Uri uri = clip.getItemAt(i).getUri();
                        if (uri != null) add(context, found, uri);
                    }
                }
            }
            if ((isImage && found.isEmpty()) || (!isImage && text.trim().isEmpty()))
                throw error(Error.INVALID_CONTENT);
            return new ExternalShareDraft(text, new ArrayList<>(found));
        } catch (ShareException e) {
            throw e;
        } catch (RuntimeException e) {
            // External parcelables, provider authorities, and extras must be treated as untrusted.
            throw error(Error.INVALID_CONTENT);
        }
    }

    private static void add(Context context, Set<Uri> found, Parcelable value) throws ShareException {
        if (!(value instanceof Uri)) throw error(Error.INVALID_CONTENT);
        Uri uri = (Uri) value;
        if (!"content".equalsIgnoreCase(uri.getScheme()) || uri.getAuthority() == null
                || uri.getAuthority().isEmpty()) throw error(Error.INVALID_CONTENT);
        ProviderInfo provider = context.getPackageManager().resolveContentProvider(uri.getAuthority(), 0);
        if (provider == null || provider.applicationInfo == null) throw error(Error.UNAVAILABLE);
        if (provider.applicationInfo.uid == context.getApplicationInfo().uid
                || context.getPackageName().equals(provider.packageName)) throw error(Error.INVALID_CONTENT);
        if (context.checkUriPermission(uri, Process.myPid(), Process.myUid(),
                Intent.FLAG_GRANT_READ_URI_PERMISSION) != PackageManager.PERMISSION_GRANTED)
            throw error(Error.UNAVAILABLE);
        found.add(uri);
        if (found.size() > MAX_IMAGES) throw error(Error.TOO_MANY_IMAGES);
    }

    public String text() { return text; }
    public int imageCount() { return images.size(); }

    /** The returned files belong to the caller, who must close the result after use or cancellation. */
    public Copied copyToCache(Context context) throws ShareException {
        if (context == null) throw error(Error.UNAVAILABLE);
        File cache = context.getCacheDir();
        if (cache == null) throw error(Error.UNAVAILABLE);
        File directory;
        try { directory = new File(cache.getCanonicalFile(), DIRECTORY_PREFIX + UUID.randomUUID()); }
        catch (IOException e) { throw error(Error.UNAVAILABLE); }
        synchronized (CACHE_LOCK) {
            cleanupStaleLocked(cache, System.currentTimeMillis());
            if (!directory.mkdir()) throw error(Error.UNAVAILABLE);
            ACTIVE_DIRECTORIES.add(directory.getAbsolutePath());
        }
        List<File> files = new ArrayList<>();
        try {
            for (Uri uri : images) {
                // A provider can change or revoke access between parsing and copying.
                Set<Uri> rechecked = new LinkedHashSet<>();
                add(context, rechecked, uri);
                String type = context.getContentResolver().getType(uri);
                if (type != null && !type.toLowerCase(Locale.ROOT).startsWith("image/"))
                    throw error(Error.INVALID_CONTENT);
                File file = new File(directory, UUID.randomUUID().toString());
                files.add(file);
                try (InputStream in = context.getContentResolver().openInputStream(uri);
                     FileOutputStream out = new FileOutputStream(file)) {
                    if (in == null) throw error(Error.UNAVAILABLE);
                    if (copyLimited(in, out, MAX_IMAGE_BYTES) == 0) throw error(Error.INVALID_CONTENT);
                }
                try (InputStream in = new FileInputStream(file)) {
                    if (!supportedImage(in)) throw error(Error.UNSUPPORTED_IMAGE);
                }
            }
            return new Copied(text, directory, files);
        } catch (ShareException e) {
            release(directory, files);
            throw e;
        } catch (IOException | RuntimeException e) {
            release(directory, files);
            throw error(Error.UNAVAILABLE);
        }
    }

    static long copyLimited(InputStream input, OutputStream output, long limit)
            throws IOException, ShareException {
        byte[] buffer = new byte[16384];
        long total = 0;
        int count;
        while ((count = input.read(buffer)) != -1) {
            if (count > limit - total) throw error(Error.TOO_LARGE);
            output.write(buffer, 0, count);
            total += count;
        }
        return total;
    }

    /** Supports JPEG and PNG without loading or decoding an untrusted bitmap in memory. */
    static boolean supportedImage(InputStream in) throws IOException {
        byte[] header = new byte[8];
        int size = 0;
        while (size < header.length) {
            int read = in.read(header, size, header.length - size);
            if (read < 0) break;
            if (read == 0) break;
            size += read;
        }
        boolean jpeg = size >= 3 && (header[0] & 255) == 0xff
                && (header[1] & 255) == 0xd8 && (header[2] & 255) == 0xff;
        boolean png = size == 8 && (header[0] & 255) == 0x89 && header[1] == 0x50
                && header[2] == 0x4e && header[3] == 0x47 && header[4] == 0x0d
                && header[5] == 0x0a && header[6] == 0x1a && header[7] == 0x0a;
        return jpeg || png;
    }

    private static void cleanup(File directory, List<File> files) {
        for (File file : files) file.delete();
        directory.delete();
    }

    private static void release(File directory, List<File> files) {
        synchronized (CACHE_LOCK) {
            cleanup(directory, files);
            ACTIVE_DIRECTORIES.remove(directory.getAbsolutePath());
        }
    }

    /** Removes only old directories and files created by this component. Never follows links. */
    static void cleanupStale(File cache, long now) {
        synchronized (CACHE_LOCK) { cleanupStaleLocked(cache, now); }
    }

    private static void cleanupStaleLocked(File cache, long now) {
        try {
            File root = cache.getCanonicalFile();
            File[] entries = root.listFiles();
            if (entries == null) return;
            for (File directory : entries) {
                String name = directory.getName();
                if (!name.startsWith(DIRECTORY_PREFIX) || !isUuid(name.substring(DIRECTORY_PREFIX.length()))
                        || ACTIVE_DIRECTORIES.contains(directory.getAbsolutePath())
                        || !directory.isDirectory() || !isDirectPath(root, directory)
                        || !isStale(directory, now)) continue;
                File[] files = directory.listFiles();
                if (files == null) continue;
                boolean safe = true;
                for (File file : files) {
                    if (!isUuid(file.getName()) || !file.isFile() || !isDirectPath(directory, file)
                            || !isStale(file, now)) { safe = false; break; }
                }
                if (!safe) continue;
                for (File file : files) file.delete();
                directory.delete();
            }
        } catch (IOException | SecurityException ignored) {
            // Cleanup is best-effort: the current share must not depend on old cache entries.
        }
    }

    private static boolean isDirectPath(File parent, File child) throws IOException {
        return child.getCanonicalFile().equals(new File(parent.getCanonicalFile(), child.getName()).getAbsoluteFile());
    }

    private static boolean isStale(File file, long now) {
        long modified = file.lastModified();
        return modified > 0 && modified <= now && now - modified >= STALE_AFTER_MS;
    }

    private static boolean isUuid(String name) {
        try { return UUID.fromString(name).toString().equals(name); }
        catch (IllegalArgumentException ignored) { return false; }
    }

    private static ShareException error(Error code) {
        switch (code) {
            case UNSUPPORTED: return new ShareException(code, "Этот тип данных не поддерживается");
            case INVALID_CONTENT: return new ShareException(code, "Не удалось прочитать переданные данные");
            case UNSUPPORTED_IMAGE: return new ShareException(code, "Поддерживаются только изображения JPEG и PNG");
            case TOO_MANY_IMAGES: return new ShareException(code, "Можно выбрать не более 10 изображений");
            case TOO_LARGE: return new ShareException(code, "Изображение больше 20 МБ");
            default: return new ShareException(code, "Переданные файлы недоступны");
        }
    }

    public static final class Copied implements AutoCloseable {
        private final String text;
        private final File directory;
        private final List<File> files;
        private boolean closed;
        private Copied(String text, File directory, List<File> files) {
            this.text = text;
            this.directory = directory;
            this.files = Collections.unmodifiableList(new ArrayList<>(files));
        }
        public String text() { return text; }
        public List<File> files() { return files; }
        /** Call only after the upload worker has stopped using these files. */
        @Override public synchronized void close() {
            if (!closed) { closed = true; release(directory, files); }
        }
    }
}
