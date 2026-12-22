package com.vktea.photos;

import static org.junit.Assert.*;

import android.content.Context;
import android.content.ContentProvider;
import android.content.ContentValues;
import android.content.pm.ProviderInfo;
import android.content.pm.PackageManager;
import android.content.res.XmlResourceParser;
import android.database.Cursor;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Color;
import android.graphics.RectF;
import android.media.ExifInterface;
import android.net.Uri;
import android.os.ParcelFileDescriptor;

import androidx.core.content.FileProvider;
import com.vktea.R;

import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.annotation.Config;
import org.robolectric.annotation.GraphicsMode;
import org.robolectric.annotation.Implements;
import org.robolectric.annotation.Implementation;
import org.robolectric.shadows.ShadowContentResolver;
import org.xmlpull.v1.XmlPullParser;

import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.RandomAccessFile;

@RunWith(RobolectricTestRunner.class)
@Config(sdk = 28, shadows = PhotoEditProcessorTest.FakeFileProvider.class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
public class PhotoEditProcessorTest {
    private Context context;
    private File directory;
    private SyntheticSource source;

    @Before public void setup() throws Exception {
        context = RuntimeEnvironment.getApplication();
        source = new SyntheticSource(); ProviderInfo info = new ProviderInfo(); info.authority = "synthetic.photo.source";
        source.attachInfo(context, info);
        ShadowContentResolver.registerProviderInternal(info.authority, source);
        directory = new File(context.getCacheDir(), "album_photo_edits");
        assertTrue(directory.isDirectory() || directory.mkdirs());
    }
    private Uri uri(File file) {
        source.files.put(file.getName(), file);
        return Uri.parse("content://synthetic.photo.source/" + file.getName());
    }

    // AndroidX compares Linux path separators; Windows-host Robolectric cannot
    // exercise its actual strategy. Device/emulator validation covers that part.
    @Implements(value = FileProvider.class, isInAndroidSdk = false)
    public static class FakeFileProvider {
        @Implementation public static Uri getUriForFile(Context context, String authority, File file) {
            return Uri.parse("content://" + authority + "/album_photo_edits/" + file.getName());
        }
    }
    public static class SyntheticSource extends ContentProvider {
        final java.util.Map<String, File> files = new java.util.HashMap<>();
        @Override public boolean onCreate() { return true; }
        @Override public ParcelFileDescriptor openFile(Uri uri, String mode) throws java.io.FileNotFoundException {
            File file = files.get(uri.getLastPathSegment());
            if (file == null) throw new java.io.FileNotFoundException();
            return ParcelFileDescriptor.open(file, ParcelFileDescriptor.MODE_READ_ONLY);
        }
        @Override public Cursor query(Uri uri, String[] projection, String selection, String[] args, String order) { return null; }
        @Override public String getType(Uri uri) { return "image/*"; }
        @Override public Uri insert(Uri uri, ContentValues values) { return null; }
        @Override public int delete(Uri uri, String selection, String[] args) { return 0; }
        @Override public int update(Uri uri, ContentValues values, String selection, String[] args) { return 0; }
    }
    private File png() throws IOException {
        File file = File.createTempFile("user-source-", ".png", directory);
        Bitmap bitmap = Bitmap.createBitmap(4, 2, Bitmap.Config.ARGB_8888);
        bitmap.eraseColor(Color.TRANSPARENT);
        bitmap.setPixel(0, 0, Color.RED); bitmap.setPixel(3, 0, Color.BLUE);
        try (FileOutputStream stream = new FileOutputStream(file)) {
            assertTrue(bitmap.compress(Bitmap.CompressFormat.PNG, 100, stream));
        }
        bitmap.recycle(); return file;
    }

    @Test public void rotateThenCropUsesCoordinatesOfRotatedImage() throws Exception {
        Bitmap source = Bitmap.createBitmap(4, 2, Bitmap.Config.ARGB_8888);
        source.eraseColor(Color.BLACK); source.setPixel(0, 0, Color.RED); source.setPixel(3, 1, Color.BLUE);
        Bitmap result = PhotoEditProcessor.transform(source, 90, new RectF(0, 0, 1, .5f));
        assertEquals(2, result.getWidth()); assertEquals(2, result.getHeight());
        assertEquals(Color.RED, result.getPixel(1, 0));
        assertEquals(Color.BLACK, result.getPixel(0, 1));
        assertFalse(source.isRecycled());
        result.recycle(); source.recycle();
    }

    @Test public void pngTransparencySurvivesAndOnlyOwnedResultCanBeDeleted() throws Exception {
        File original = png();
        Bitmap loaded = PhotoEditProcessor.load(context, uri(original));
        assertEquals(Color.TRANSPARENT, loaded.getPixel(1, 1));
        Bitmap result = PhotoEditProcessor.transform(loaded, 0, new RectF(0, 0, 1, 1));
        assertNotSame(loaded, result);
        PhotoEditProcessor.Output output = PhotoEditProcessor.write(context, result);
        assertTrue(output.file.getName().endsWith(".png"));
        Bitmap decoded = BitmapFactory.decodeFile(output.file.getAbsolutePath());
        assertNotNull(decoded); assertEquals(0, Color.alpha(decoded.getPixel(1, 1))); decoded.recycle();
        assertTrue(PhotoEditProcessor.isOwned(context, output.uri));
        assertFalse(PhotoEditProcessor.deleteOwned(context, uri(original)));
        Uri other = Uri.parse("content://" + context.getPackageName() + ".photo-files/photo_share/" + output.file.getName());
        assertFalse(PhotoEditProcessor.deleteOwned(context, other));
        assertTrue(PhotoEditProcessor.deleteOwned(context, output.uri));
        assertFalse(output.file.exists()); assertTrue(original.exists());
        original.delete(); result.recycle(); loaded.recycle();
    }

    @Test public void exifOrientationIsAppliedAndOutputHasNoGps() throws Exception {
        File original = File.createTempFile("user-source-", ".jpg", directory);
        Bitmap bitmap = Bitmap.createBitmap(12, 6, Bitmap.Config.ARGB_8888); bitmap.eraseColor(Color.RED);
        try (FileOutputStream stream = new FileOutputStream(original)) { assertTrue(bitmap.compress(Bitmap.CompressFormat.JPEG, 95, stream)); }
        bitmap.recycle();
        ExifInterface exif = new ExifInterface(original.getAbsolutePath());
        exif.setAttribute(ExifInterface.TAG_ORIENTATION, Integer.toString(ExifInterface.ORIENTATION_ROTATE_90));
        exif.setAttribute(ExifInterface.TAG_GPS_LATITUDE, "50/1,0/1,0/1");
        exif.setAttribute(ExifInterface.TAG_GPS_LATITUDE_REF, "N"); exif.saveAttributes();
        Bitmap loaded = PhotoEditProcessor.load(context, uri(original));
        assertEquals(6, loaded.getWidth()); assertEquals(12, loaded.getHeight());
        PhotoEditProcessor.Output output = PhotoEditProcessor.write(context, loaded);
        ExifInterface stripped = new ExifInterface(output.file.getAbsolutePath());
        assertNull(stripped.getAttribute(ExifInterface.TAG_GPS_LATITUDE));
        int orientation = stripped.getAttributeInt(ExifInterface.TAG_ORIENTATION, ExifInterface.ORIENTATION_UNDEFINED);
        assertTrue(orientation == ExifInterface.ORIENTATION_UNDEFINED || orientation == ExifInterface.ORIENTATION_NORMAL);
        PhotoEditProcessor.delete(output); original.delete(); loaded.recycle();
    }

    @Test public void oversizedAndAnimatedInputAreRejectedWithoutTouchingOriginal() throws Exception {
        File large = File.createTempFile("user-source-", ".jpg", directory);
        try (RandomAccessFile writer = new RandomAccessFile(large, "rw")) { writer.setLength(PhotoEditProcessor.MAX_BYTES + 1); }
        try { PhotoEditProcessor.load(context, uri(large)); fail("Oversized image accepted"); } catch (IOException expected) { }
        assertEquals(PhotoEditProcessor.MAX_BYTES + 1, large.length());
        File gif = File.createTempFile("user-source-", ".gif", directory);
        try (FileOutputStream out = new FileOutputStream(gif)) { out.write("GIF89a000000".getBytes(java.nio.charset.StandardCharsets.US_ASCII)); }
        try { PhotoEditProcessor.load(context, uri(gif)); fail("GIF accepted"); } catch (PhotoEditProcessor.AnimatedImageException expected) { }
        File webp = File.createTempFile("user-source-", ".webp", directory);
        try (FileOutputStream out = new FileOutputStream(webp)) {
            out.write(new byte[]{'R','I','F','F',14,0,0,0,'W','E','B','P','V','P','8','X',1,0,0,0,2,0});
        }
        try { PhotoEditProcessor.load(context, uri(webp)); fail("Animated WebP accepted"); } catch (PhotoEditProcessor.AnimatedImageException expected) { }
        File apng = File.createTempFile("user-source-", ".png", directory);
        try (FileOutputStream out = new FileOutputStream(apng)) {
            out.write(new byte[]{(byte)137,'P','N','G',13,10,26,10,0,0,0,0,'a','c','T','L'});
        }
        try { PhotoEditProcessor.load(context, uri(apng)); fail("Animated PNG accepted"); } catch (PhotoEditProcessor.AnimatedImageException expected) { }
        assertTrue(gif.exists()); large.delete(); gif.delete(); webp.delete(); apng.delete();
    }

    @Test public void invalidCropIsRejected() {
        Bitmap bitmap = Bitmap.createBitmap(10, 10, Bitmap.Config.ARGB_8888);
        try { PhotoEditProcessor.transform(bitmap, 45, new RectF(0, 0, 1, 1)); fail(); } catch (IOException expected) { }
        try { PhotoEditProcessor.transform(bitmap, 90, new RectF(.5f, 0, .5f, 1)); fail(); } catch (IOException expected) { }
        try { PhotoEditProcessor.transform(bitmap, 0, new RectF(Float.NaN, 0, 1, 1)); fail(); } catch (IOException expected) { }
        assertFalse(bitmap.isRecycled()); bitmap.recycle();
    }

    @Test public void staleCleanupPreservesActiveAndUnrelatedFiles() throws Exception {
        Bitmap bitmap = Bitmap.createBitmap(2, 2, Bitmap.Config.ARGB_8888);
        PhotoEditProcessor.Output active = PhotoEditProcessor.write(context, bitmap);
        assertTrue(active.file.setLastModified(1));
        File stale = File.createTempFile("edit-output-", ".png", directory); assertTrue(stale.setLastModified(1));
        File unrelated = File.createTempFile("user-source-", ".png", directory); assertTrue(unrelated.setLastModified(1));
        PhotoEditProcessor.Output second = PhotoEditProcessor.write(context, bitmap);
        assertTrue(active.file.exists()); assertFalse(stale.exists()); assertTrue(unrelated.exists());
        PhotoEditProcessor.delete(active); PhotoEditProcessor.delete(second); unrelated.delete(); bitmap.recycle();
    }

    @Test public void allExifTransformsHandleFlipsAndRotations() {
        int[] pixels = {Color.RED, Color.GREEN, Color.BLUE, Color.WHITE};
        int[][] expected = {
                {Color.RED, Color.GREEN, Color.BLUE, Color.WHITE},
                {Color.GREEN, Color.RED, Color.WHITE, Color.BLUE},
                {Color.WHITE, Color.BLUE, Color.GREEN, Color.RED},
                {Color.BLUE, Color.WHITE, Color.RED, Color.GREEN},
                {Color.RED, Color.BLUE, Color.GREEN, Color.WHITE},
                {Color.BLUE, Color.RED, Color.WHITE, Color.GREEN},
                {Color.WHITE, Color.GREEN, Color.BLUE, Color.RED},
                {Color.GREEN, Color.WHITE, Color.RED, Color.BLUE}
        };
        Bitmap source = Bitmap.createBitmap(pixels, 2, 2, Bitmap.Config.ARGB_8888);
        for (int orientation = 1; orientation <= 8; orientation++) {
            Bitmap result = Bitmap.createBitmap(source, 0, 0, 2, 2, PhotoEditProcessor.orientationMatrix(orientation), false);
            for (int i = 0; i < 4; i++) assertEquals("EXIF " + orientation + " pixel " + i, expected[orientation - 1][i], result.getPixel(i % 2, i / 2));
            if (result != source) result.recycle();
        }
        source.recycle();
    }

    @Test public void editorProviderIsPrivateAndExposesOnlyDedicatedDirectory() throws Exception {
        String authority = context.getPackageName() + ".photo-edit-files";
        ProviderInfo info = context.getPackageManager().resolveContentProvider(authority, PackageManager.GET_META_DATA);
        assertNotNull(info); assertFalse(info.exported); assertTrue(info.grantUriPermissions);
        assertEquals(R.xml.photo_edit_paths, info.metaData.getInt("android.support.FILE_PROVIDER_PATHS"));
        XmlResourceParser paths = context.getResources().getXml(R.xml.photo_edit_paths);
        try {
            int entries = 0;
            while (paths.next() != XmlPullParser.END_DOCUMENT) {
                if (paths.getEventType() != XmlPullParser.START_TAG || "paths".equals(paths.getName())) continue;
                entries++; assertEquals("cache-path", paths.getName());
                assertEquals("album_photo_edits", paths.getAttributeValue(null, "name"));
                assertEquals("album_photo_edits/", paths.getAttributeValue(null, "path"));
            }
            assertEquals(1, entries);
        } finally { paths.close(); }
    }
}
