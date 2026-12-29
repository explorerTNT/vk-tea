package com.vktea.msg;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotSame;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertSame;
import static org.junit.Assert.assertTrue;
import static org.robolectric.Shadows.shadowOf;

import android.graphics.Bitmap;
import android.graphics.drawable.BitmapDrawable;
import android.os.Looper;
import android.view.View;
import android.widget.ImageView;

import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.annotation.Config;
import org.robolectric.annotation.LooperMode;

import java.io.File;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.function.BooleanSupplier;

/** Аватар не должен скачиваться повторно при прокрутке и смене размера снимка. */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 28)
@LooperMode(LooperMode.Mode.PAUSED)
public class AvatarStoreTest {
    private static final String SMALL = "https://sun1-19.userapi.com/s/v1/if1/Kq1abc/def.jpg?size=100x100&quality=96&ava=1";
    private static final String LARGE = "https://sun2-9.userapi.com/s/v1/if1/Kq1abc/def.jpg?size=200x200&quality=96&ava=1";
    private static final String OTHER = "https://sun1-19.userapi.com/s/v1/if1/zz9other/pic.jpg?size=100x100&ava=1";
    private static final int PLACEHOLDER = android.R.drawable.ic_menu_gallery;

    private final FakeLoader loader = new FakeLoader();
    private final MemoryStorage storage = new MemoryStorage();
    private final AvatarStore store = new AvatarStore(loader, storage);

    @Test public void theFirstBindLoadsOnceAndEveryNextOneIsServedFromMemory() {
        ImageView view = view(120);
        store.bind(view, 7, SMALL, PLACEHOLDER);
        await(() -> loader.requests.size() == 1);
        Bitmap bitmap = Bitmap.createBitmap(128, 128, Bitmap.Config.ARGB_8888);
        loader.succeed(bitmap);
        idle();
        assertSame(bitmap, shown(view));
        assertEquals(1, storage.writes);

        store.bind(view, 7, SMALL, PLACEHOLDER);
        idle();
        assertEquals("переклейка строки не ходит в сеть", 1, loader.requests.size());
        assertSame(bitmap, shown(view));
    }

    @Test public void anotherSizeOfTheSamePhotoIsNotANewPhoto() {
        ImageView view = view(120);
        store.bind(view, 7, SMALL, PLACEHOLDER);
        await(() -> loader.requests.size() == 1);
        Bitmap bitmap = Bitmap.createBitmap(128, 128, Bitmap.Config.ARGB_8888);
        loader.succeed(bitmap);
        idle();
        store.bind(view, 7, LARGE, PLACEHOLDER);
        idle();
        assertEquals(1, loader.requests.size());
        assertSame(bitmap, shown(view));
    }

    @Test public void aChangedPhotoIsRefreshedWhileTheOldOneStaysVisible() {
        ImageView view = view(120);
        store.bind(view, 7, SMALL, PLACEHOLDER);
        await(() -> loader.requests.size() == 1);
        Bitmap first = Bitmap.createBitmap(128, 128, Bitmap.Config.ARGB_8888);
        loader.succeed(first);
        idle();
        store.bind(view, 7, OTHER, PLACEHOLDER);
        await(() -> loader.requests.size() == 2);
        assertSame("пока идёт загрузка, остаётся прежний снимок", first, shown(view));
        Bitmap second = Bitmap.createBitmap(128, 128, Bitmap.Config.ARGB_8888);
        loader.succeed(second);
        idle();
        assertSame(second, shown(view));
    }

    @Test public void aCopySavedEarlierIsShownWithoutTheNetwork() {
        Bitmap bitmap = Bitmap.createBitmap(128, 128, Bitmap.Config.ARGB_8888);
        storage.files.put("u7@128", bitmap);
        storage.sources.put("u7@128", AvatarStore.fingerprint(SMALL));
        AvatarStore restarted = new AvatarStore(loader, storage);
        ImageView view = view(120);
        restarted.bind(view, 7, SMALL, PLACEHOLDER);
        await(() -> shown(view) == bitmap);
        idle();
        assertEquals(0, loader.requests.size());
    }

    @Test public void anAnswerForAViewThatAlreadyMovedOnIsIgnored() {
        ImageView view = view(120);
        store.bind(view, 7, SMALL, PLACEHOLDER);
        await(() -> loader.requests.size() == 1);
        store.bind(view, 8, OTHER, PLACEHOLDER);
        await(() -> loader.requests.size() == 2);
        Bitmap second = Bitmap.createBitmap(128, 128, Bitmap.Config.ARGB_8888);
        loader.succeed(1, second);
        idle();
        assertSame(second, shown(view));
        Bitmap late = Bitmap.createBitmap(128, 128, Bitmap.Config.ARGB_8888);
        loader.succeed(0, late);
        idle();
        assertSame("чужой ответ не подменяет аватар", second, shown(view));
    }

    @Test public void aFailedRefreshKeepsTheCachedPhotoAndAFailedFirstLoadThePlaceholder() {
        ImageView view = view(120);
        store.bind(view, 7, SMALL, PLACEHOLDER);
        await(() -> loader.requests.size() == 1);
        loader.fail();
        idle();
        assertEquals("неудача ничего не записывает", 0, storage.writes);
        assertNotSame(null, view.getDrawable());

        Bitmap bitmap = Bitmap.createBitmap(128, 128, Bitmap.Config.ARGB_8888);
        store.bind(view, 7, SMALL, PLACEHOLDER);
        await(() -> loader.requests.size() == 2);
        loader.succeed(0, bitmap);
        idle();
        assertSame(bitmap, shown(view));

        store.bind(view, 7, OTHER, PLACEHOLDER);
        await(() -> loader.requests.size() == 3);
        loader.fail();
        idle();
        assertSame("неудачная замена оставляет прежний снимок", bitmap, shown(view));
        assertEquals(1, storage.writes);
    }

    @Test public void viewsWaitingForTheSameAvatarShareOneRequest() {
        ImageView first = view(120);
        ImageView second = view(120);
        store.bind(first, 7, SMALL, PLACEHOLDER);
        store.bind(second, 7, SMALL, PLACEHOLDER);
        await(() -> loader.requests.size() == 1);
        Bitmap bitmap = Bitmap.createBitmap(128, 128, Bitmap.Config.ARGB_8888);
        loader.succeed(bitmap);
        idle();
        assertEquals(1, loader.requests.size());
        assertSame(bitmap, shown(first));
        assertSame(bitmap, shown(second));
    }

    @Test public void copiesFollowTheSizeOfTheView() {
        ImageView small = view(120);
        store.bind(small, 7, SMALL, PLACEHOLDER);
        ImageView medium = view(200);
        store.bind(medium, 8, OTHER, PLACEHOLDER);
        ImageView large = view(300);
        store.bind(large, 9, OTHER, PLACEHOLDER);
        ImageView unmeasured = new ImageView(RuntimeEnvironment.getApplication());
        store.bind(unmeasured, 10, OTHER, PLACEHOLDER);
        await(() -> loader.requests.size() == 4);
        List<String> sizes = new ArrayList<>();
        for (String request : loader.requests) sizes.add(request.substring(request.lastIndexOf(' ') + 1));
        assertEquals(List.of("128", "256", "512", "256"), sizes);
    }

    @Test public void withoutAnOwnerTheAddressOfThePhotoIsTheKey() {
        ImageView view = view(120);
        store.bind(view, 0, SMALL, PLACEHOLDER);
        await(() -> loader.requests.size() == 1);
        Bitmap bitmap = Bitmap.createBitmap(128, 128, Bitmap.Config.ARGB_8888);
        loader.succeed(bitmap);
        idle();
        store.bind(view, 0, LARGE, PLACEHOLDER);
        idle();
        assertEquals(1, loader.requests.size());
        assertSame(bitmap, shown(view));
        store.bind(view, 0, "", PLACEHOLDER);
        idle();
        assertEquals("без адреса и владельца показывается заглушка", 1, loader.requests.size());
        assertNotSame(bitmap, shown(view));
    }

    @Test public void theFingerprintIgnoresTheMirrorAndTheDeliveryParameters() {
        assertEquals(AvatarStore.fingerprint(SMALL), AvatarStore.fingerprint(LARGE));
        assertTrue(!AvatarStore.fingerprint(SMALL).equals(AvatarStore.fingerprint(OTHER)));
        assertEquals(40, AvatarStore.fingerprint(SMALL).length());
        assertEquals("", AvatarStore.fingerprint(null));
        assertEquals("", AvatarStore.fingerprint("  "));
    }

    @Test public void theFolderKeepsOneCopyPerOwnerAndIsClearedTogether() {
        File dir = new File(RuntimeEnvironment.getApplication().getCacheDir(), "avatars-test");
        AvatarStore.Files files = new AvatarStore.Files(dir);
        Bitmap bitmap = Bitmap.createBitmap(16, 16, Bitmap.Config.ARGB_8888);
        files.write("u7@256", "first", bitmap);
        assertEquals("first", files.source("u7@256"));
        files.write("u7@256", "second", bitmap);
        assertEquals("second", files.source("u7@256"));
        assertEquals(1, dir.listFiles().length);
        files.clear();
        assertEquals(0, dir.listFiles().length);
        assertNull(files.source("u7@256"));
    }

    private static ImageView view(int pixels) {
        ImageView view = new ImageView(RuntimeEnvironment.getApplication());
        int spec = View.MeasureSpec.makeMeasureSpec(pixels, View.MeasureSpec.EXACTLY);
        view.measure(spec, spec);
        view.layout(0, 0, pixels, pixels);
        return view;
    }

    private static Bitmap shown(ImageView view) {
        return view.getDrawable() instanceof BitmapDrawable ? ((BitmapDrawable) view.getDrawable()).getBitmap() : null;
    }

    private static void idle() { shadowOf(Looper.getMainLooper()).idle(); }

    /** Дисковый шаг идёт в другом потоке: ждём условие, разгружая главную очередь. */
    private static void await(BooleanSupplier condition) {
        long until = System.currentTimeMillis() + 5_000;
        while (!condition.getAsBoolean() && System.currentTimeMillis() < until) {
            idle();
            try { Thread.sleep(5); } catch (InterruptedException ignored) { Thread.currentThread().interrupt(); }
        }
        idle();
        assertTrue(condition.getAsBoolean());
    }

    private static final class FakeLoader implements AvatarStore.Loader {
        final List<String> requests = new ArrayList<>();
        final List<AvatarStore.Receiver> receivers = new ArrayList<>();
        @Override public void load(String url, int size, AvatarStore.Receiver receiver) {
            requests.add(url + " " + size);
            receivers.add(receiver);
        }
        void succeed(Bitmap bitmap) { succeed(0, bitmap); }
        /** Отвечает на запрос с нужным номером: ответы могут приходить в любом порядке. */
        void succeed(int index, Bitmap bitmap) { receivers.remove(index).ready(bitmap); }
        void fail() { receivers.remove(0).failed(); }
    }

    private static final class MemoryStorage implements AvatarStore.Storage {
        final Map<String, Bitmap> files = new HashMap<>();
        final Map<String, String> sources = new HashMap<>();
        int writes;
        @Override public Bitmap read(String key) { return files.get(key); }
        @Override public String source(String key) { return sources.get(key); }
        @Override public void write(String key, String source, Bitmap bitmap) {
            files.put(key, bitmap); sources.put(key, source); writes++;
        }
        @Override public void clear() { files.clear(); sources.clear(); }
    }
}
