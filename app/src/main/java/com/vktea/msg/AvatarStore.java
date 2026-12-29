package com.vktea.msg;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.drawable.Drawable;
import android.os.Handler;
import android.os.Looper;
import android.util.LruCache;
import android.widget.ImageView;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import com.bumptech.glide.Glide;
import com.bumptech.glide.request.target.CustomTarget;
import com.bumptech.glide.request.transition.Transition;
import com.vktea.R;

import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * Аватарки по владельцу: память приложения и своя папка в кэше.
 * Повторная привязка строки не скачивает фотографию заново, а другой размер
 * того же снимка (photo_100 вместо photo_200) не считается новой фотографией.
 * Методы вызываются только из главного потока.
 */
final class AvatarStore {
    /** Готовит круглый рисунок нужного размера; ответ приходит в главном потоке. */
    interface Loader {
        void load(String url, int size, Receiver receiver);
    }
    interface Receiver {
        void ready(Bitmap bitmap);
        void failed();
    }
    /** Папка на диске; в тестах заменяется картой. */
    interface Storage {
        Bitmap read(String key);
        String source(String key);
        void write(String key, String source, Bitmap bitmap);
        void clear();
    }

    private static final long MEMORY_BYTES = 12L * 1024 * 1024;
    private static final long DISK_LIMIT_BYTES = 16L * 1024 * 1024;
    private static final long DISK_TRIM_ABOVE_BYTES = 24L * 1024 * 1024;
    private static final long SETTLE_TIMEOUT_MILLIS = 60_000L;
    private static AvatarStore instance;

    private final Loader loader;
    private final Storage storage;
    private final ExecutorService disk = Executors.newSingleThreadExecutor();
    private final Handler main = new Handler(Looper.getMainLooper());
    private final LruCache<String, Entry> memory = new LruCache<String, Entry>((int) MEMORY_BYTES) {
        @Override protected int sizeOf(String key, Entry entry) { return entry.bitmap.getByteCount(); }
    };
    private final Map<String, List<Waiter>> pending = new HashMap<>();

    private static final class Entry {
        final Bitmap bitmap;
        final String source;
        Entry(Bitmap bitmap, String source) { this.bitmap = bitmap; this.source = source; }
    }
    private static final class Waiter {
        final ImageView target;
        final Object token;
        Waiter(ImageView target, Object token) { this.target = target; this.token = token; }
    }

    AvatarStore(Loader loader, Storage storage) {
        this.loader = loader;
        this.storage = storage;
    }

    static AvatarStore get(Context context) {
        synchronized (AvatarStore.class) {
            if (instance == null) {
                Context app = context.getApplicationContext();
                instance = new AvatarStore(new GlideLoader(app), new Files(app));
            }
            return instance;
        }
    }

    /**
     * Показывает аватар владельца {@code id}. Пока идёт загрузка, остаётся прежний рисунок
     * или заглушка; ответ применяется, только если просмотр всё ещё ждёт именно этот запрос.
     */
    void bind(ImageView target, long id, String url, int placeholder) {
        String source = fingerprint(url);
        if (id == 0 && source.isEmpty()) {
            target.setTag(R.id.avatar_request, null);
            target.setImageResource(placeholder);
            return;
        }
        int size = bucket(target);
        String key = key(id, source, size);
        Object token = new Object();
        target.setTag(R.id.avatar_request, token);
        Entry entry = memory.get(key);
        if (entry != null) target.setImageBitmap(entry.bitmap);
        else target.setImageResource(placeholder);
        if (entry != null && entry.source.equals(source)) return;
        Bitmap shown = entry == null ? null : entry.bitmap;
        String known = entry == null ? null : entry.source;
        disk.execute(() -> {
            Bitmap found = shown;
            String from = known;
            if (found == null) {
                found = storage.read(key);
                if (found != null) {
                    from = storage.source(key);
                    if (from != null) memory.put(key, new Entry(found, from));
                }
            }
            Bitmap bitmap = found;
            String stored = from;
            main.post(() -> resolved(key, url, source, size, bitmap, stored, target, token));
        });
    }

    private void resolved(String key, String url, String source, int size, Bitmap bitmap, String stored,
                          ImageView target, Object token) {
        if (bitmap != null) {
            deliver(target, token, bitmap);
            if (source.isEmpty() || source.equals(stored)) return;
        }
        if (source.isEmpty()) return;
        String request = key + "|" + source;
        List<Waiter> waiters = pending.get(request);
        if (waiters == null) {
            waiters = new ArrayList<>();
            pending.put(request, waiters);
            loader.load(url, size, new Receiver() {
                @Override public void ready(Bitmap loaded) {
                    memory.put(key, new Entry(loaded, source));
                    disk.execute(() -> storage.write(key, source, loaded));
                    settle(request, loaded);
                }
                @Override public void failed() { settle(request, null); }
            });
            // Страховка: если ответ так и не придёт, ждущие строки освобождаются, а не копятся.
            main.postDelayed(() -> settle(request, null), SETTLE_TIMEOUT_MILLIS);
        }
        waiters.add(new Waiter(target, token));
    }

    private void settle(String request, @Nullable Bitmap bitmap) {
        List<Waiter> waiters = pending.remove(request);
        if (bitmap == null || waiters == null) return;
        for (Waiter waiter : waiters) deliver(waiter.target, waiter.token, bitmap);
    }

    private static void deliver(ImageView target, Object token, Bitmap bitmap) {
        if (target.getTag(R.id.avatar_request) == token) target.setImageBitmap(bitmap);
    }

    /** Очистка кэша из настроек: память сразу, папку в фоне. */
    void clearAll() {
        memory.evictAll();
        disk.execute(storage::clear);
    }

    private static String key(long id, String source, int size) {
        return (id != 0 ? "u" + id : "url" + source) + "@" + size;
    }

    /** Копия берётся под размер просмотра, но не мельче 128 и не крупнее 512 пикселей. */
    static int bucket(ImageView target) {
        int px = Math.max(target.getWidth(), target.getHeight());
        if (px <= 0) {
            android.view.ViewGroup.LayoutParams params = target.getLayoutParams();
            if (params != null && params.width > 0 && params.height > 0) px = Math.max(params.width, params.height);
        }
        if (px <= 0 || px > 128 && px <= 256) return 256;
        return px <= 128 ? 128 : 512;
    }

    /**
     * Отпечаток снимка без сервера, папки доставки и параметров: у разных размеров
     * одного фото совпадают последние два сегмента пути, у другого фото они другие.
     */
    static String fingerprint(String url) {
        if (url == null) return "";
        String value = url.trim();
        if (value.isEmpty()) return "";
        int scheme = value.indexOf("://");
        int start = scheme < 0 ? 0 : value.indexOf('/', scheme + 3);
        int end = value.indexOf('?', start < 0 ? 0 : start);
        String path = start < 0 ? value : value.substring(start, end < 0 ? value.length() : end);
        String[] parts = path.split("/");
        String tail = parts.length >= 2 ? parts[parts.length - 2] + "/" + parts[parts.length - 1] : path;
        try {
            StringBuilder hex = new StringBuilder(40);
            for (byte b : MessageDigest.getInstance("SHA-1").digest(tail.getBytes(StandardCharsets.UTF_8)))
                hex.append(String.format(Locale.US, "%02x", b));
            return hex.toString();
        } catch (NoSuchAlgorithmException impossible) { throw new AssertionError("SHA-1 unavailable"); }
    }

    /** Загружает и подрезает круг Glide без привязки к просмотру: строка могла уже уехать. */
    private static final class GlideLoader implements Loader {
        private final Context app;
        GlideLoader(Context app) { this.app = app; }
        @Override public void load(String url, int size, Receiver receiver) {
            Glide.with(app).asBitmap().load(url).circleCrop()
                    .into(new CustomTarget<Bitmap>(size, size) {
                        @Override public void onResourceReady(@NonNull Bitmap bitmap,
                                                              @Nullable Transition<? super Bitmap> transition) {
                            receiver.ready(bitmap);
                        }
                        @Override public void onLoadCleared(@Nullable Drawable placeholder) { }
                        @Override public void onLoadFailed(@Nullable Drawable errorDrawable) { receiver.failed(); }
                    });
        }
    }

    /** Один файл на владельца и размер; имя хранит отпечаток снимка, прежние копии удаляются. */
    static final class Files implements Storage {
        private final File dir;
        Files(Context context) { this(new File(context.getCacheDir(), "avatars")); }
        Files(File dir) { this.dir = dir; }

        private File find(String key) {
            File[] files = dir.listFiles();
            File newest = null;
            if (files == null) return null;
            for (File file : files) {
                if (!file.getName().startsWith(name(key) + "-")) continue;
                if (newest == null || file.lastModified() > newest.lastModified()) newest = file;
            }
            return newest;
        }
        private static String name(String key) { return key.replace(':', '_'); }

        @Override public Bitmap read(String key) {
            File file = find(key);
            if (file == null) return null;
            Bitmap bitmap = BitmapFactory.decodeFile(file.getAbsolutePath());
            if (bitmap == null) file.delete();
            return bitmap;
        }
        @Override public String source(String key) {
            File file = find(key);
            if (file == null) return null;
            String name = file.getName();
            int dash = name.lastIndexOf('-');
            return dash < 0 ? null : name.substring(dash + 1, name.length() - 4);
        }
        @Override public synchronized void write(String key, String source, Bitmap bitmap) {
            if (!dir.isDirectory() && !dir.mkdirs()) return;
            File[] files = dir.listFiles();
            if (files != null) for (File file : files) if (file.getName().startsWith(name(key) + "-")) file.delete();
            File target = new File(dir, name(key) + "-" + source + ".png");
            File temp = new File(dir, target.getName() + ".tmp");
            try {
                try (OutputStream out = new FileOutputStream(temp)) {
                    bitmap.compress(Bitmap.CompressFormat.PNG, 100, out);
                }
                if (!temp.renameTo(target)) {
                    target.delete();
                    if (!temp.renameTo(target)) temp.delete();
                }
            } catch (IOException ignored) {
                temp.delete();
            }
            trim();
        }
        private void trim() {
            File[] files = dir.listFiles();
            if (files == null) return;
            long total = 0;
            for (File file : files) total += file.length();
            if (total <= DISK_TRIM_ABOVE_BYTES) return;
            Arrays.sort(files, Comparator.comparingLong(File::lastModified));
            for (File file : files) {
                if (total <= DISK_LIMIT_BYTES) break;
                long length = file.length();
                if (file.delete()) total -= length;
            }
        }
        @Override public synchronized void clear() {
            File[] files = dir.listFiles();
            if (files != null) for (File file : files) file.delete();
        }
    }
}
