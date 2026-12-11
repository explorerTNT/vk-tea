package com.vktea.feed;

import static org.junit.Assert.*;

import android.content.ContentProvider;
import android.content.ContentValues;
import android.content.Context;
import android.content.pm.ProviderInfo;
import android.database.Cursor;
import android.net.Uri;
import android.os.ParcelFileDescriptor;
import android.provider.MediaStore;

import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.annotation.Config;
import org.robolectric.shadows.ShadowContentResolver;

import java.io.File;
import java.io.FileNotFoundException;
import java.io.FileOutputStream;
import java.io.IOException;
import java.nio.file.Files;
import java.util.Arrays;
import java.util.Base64;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicInteger;

@RunWith(RobolectricTestRunner.class)
@Config(sdk = 29)
public class PostPhotoBatchMediaTest {
    private static final byte[] PNG = Base64.getDecoder().decode(
            "iVBORw0KGgoAAAANSUhEUgAAAAEAAAABCAYAAAAfFcSJAAAADUlEQVQIHWP4z8DwHwAFgAI/ScLbtAAAAABJRU5ErkJggg==");
    private Context context;
    private ExecutorService workers;
    private Media media;
    private PhotoExportsTest.SyntheticProvider sources;

    @Before public void setup() {
        context = RuntimeEnvironment.getApplication();
        workers = Executors.newFixedThreadPool(2);
        PhotoExports.setCheckFactoryForTests(ignored -> () -> {});
        media = new Media();
        ProviderInfo info = new ProviderInfo(); info.authority = "media"; info.exported = false;
        media.attachInfo(context, info);
        ShadowContentResolver.registerProviderInternal("media", media);
        sources = new PhotoExportsTest.SyntheticProvider();
        ProviderInfo sourceInfo = new ProviderInfo(); sourceInfo.authority = "synthetic.batch.sources"; sourceInfo.exported = false;
        sources.attachInfo(context, sourceInfo);
        ShadowContentResolver.registerProviderInternal("synthetic.batch.sources", sources);
    }

    @After public void cleanup() {
        workers.shutdownNow();
        PhotoExports.setCheckFactoryForTests(null);
        for (File file : media.rows.values()) file.delete();
    }

    @Test public void concurrentOriginalsHaveSeparatePendingRowsAndFailureDoesNotDeleteOtherPhoto() throws Exception {
        File first = File.createTempFile("synthetic-photo-first", ".png", context.getCacheDir());
        File second = File.createTempFile("synthetic-photo-second", ".png", context.getCacheDir());
        try {
            try (FileOutputStream stream = new FileOutputStream(first)) { stream.write(PNG); }
            try (FileOutputStream stream = new FileOutputStream(second)) { stream.write(PNG); }
            File unrelated = File.createTempFile("synthetic-unrelated", ".png", context.getCacheDir());
            media.rows.put("other", unrelated);
            sources.files.put("first", first);
            sources.files.put("second", second);
            PostPhotoBatch.Result result = PostPhotoBatch.run(context,
                    Arrays.asList("content://synthetic.batch.sources/first", "content://synthetic.batch.sources/second"),
                    PhotoExports.captureCheck(context), PhotoExports::saveGallery, workers);
            assertFalse(result.cancelled);
            assertEquals("Both original streams reached separate MediaStore rows", 2, media.inserted.get());
            assertEquals(1, result.saved);
            assertEquals(1, result.failed);
            assertEquals(2, media.pendingValues.get());
            assertFalse(media.rows.containsKey("1"));
            assertTrue(media.rows.containsKey("2"));
            assertTrue(media.rows.containsKey("other"));
            assertArrayEquals(PNG, Files.readAllBytes(media.rows.get("2").toPath()));
            assertArrayEquals(PNG, Files.readAllBytes(first.toPath()));
            assertArrayEquals(PNG, Files.readAllBytes(second.toPath()));
            File cache = new File(context.getCacheDir(), "photo-share");
            File[] leftovers = cache.listFiles((dir, name) -> name.startsWith("photo-"));
            assertTrue(leftovers == null || leftovers.length == 0);
        } finally { first.delete(); second.delete(); }
    }

    public static final class Media extends ContentProvider {
        final Map<String, File> rows = new ConcurrentHashMap<>();
        final AtomicInteger inserted = new AtomicInteger(), pendingValues = new AtomicInteger();
        @Override public boolean onCreate() { return true; }
        @Override public String getType(Uri uri) { return "image/png"; }
        @Override public Cursor query(Uri uri, String[] projection, String selection, String[] args, String order) { return null; }
        @Override public Uri insert(Uri uri, ContentValues values) {
            int id = inserted.incrementAndGet();
            if (Integer.valueOf(1).equals(values.getAsInteger(MediaStore.Images.Media.IS_PENDING))) pendingValues.incrementAndGet();
            try {
                File file = File.createTempFile("synthetic-batch-media", ".png", getContext().getCacheDir());
                rows.put(Integer.toString(id), file);
                return uri.buildUpon().appendPath(Integer.toString(id)).build();
            } catch (Exception failure) { return null; }
        }
        @Override public int update(Uri uri, ContentValues values, String where, String[] args) {
            return "1".equals(uri.getLastPathSegment()) ? 0 : 1;
        }
        @Override public int delete(Uri uri, String where, String[] args) {
            File file = rows.remove(uri.getLastPathSegment());
            if (file != null) file.delete();
            return 1;
        }
        @Override public ParcelFileDescriptor openFile(Uri uri, String mode) throws FileNotFoundException {
            File file = rows.get(uri.getLastPathSegment());
            if (file == null) throw new FileNotFoundException();
            return ParcelFileDescriptor.open(file, ParcelFileDescriptor.MODE_WRITE_ONLY | ParcelFileDescriptor.MODE_TRUNCATE);
        }
    }
}
