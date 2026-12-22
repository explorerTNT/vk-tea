package com.vktea.photos;

import static org.junit.Assert.*;
import static org.robolectric.Shadows.shadowOf;

import android.content.Context;
import android.net.Uri;
import android.os.Looper;
import com.vktea.auth.Session;
import org.json.JSONObject;
import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.annotation.Config;
import org.robolectric.annotation.LooperMode;

import java.io.ByteArrayInputStream;
import java.io.File;
import java.io.IOException;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.BooleanSupplier;
import okhttp3.HttpUrl;

@RunWith(RobolectricTestRunner.class)
@Config(sdk = 28)
@LooperMode(LooperMode.Mode.PAUSED)
public class PhotoAlbumUploaderTest {
    private static final Uri URI = Uri.parse("content://synthetic/picture");
    private static final byte[] JPEG = {(byte) 0xff, (byte) 0xd8, (byte) 0xff, 0x10};
    private Context app;
    private FakeTransport transport;
    private PhotoAlbumUploader uploader;

    @Before public void setup() {
        app = RuntimeEnvironment.getApplication();
        app.getSharedPreferences("photo_album_save_guard", Context.MODE_PRIVATE).edit().clear().commit();
        Session.save(app, "synthetic", "42");
        transport = new FakeTransport();
        uploader = new PhotoAlbumUploader(app, uri -> new ByteArrayInputStream(JPEG), transport);
    }
    @After public void cleanup() { Session.clear(app); }

    private PhotoAlbumUploader.Result send(PhotoAlbumUploader target) throws Exception {
        AtomicReference<PhotoAlbumUploader.Result> result = new AtomicReference<>();
        assertTrue(target.upload(URI, 9, value -> {
            assertEquals(Looper.getMainLooper(), Looper.myLooper()); result.set(value);
        }));
        long end = System.currentTimeMillis() + 10000;
        while (result.get() == null && System.currentTimeMillis() < end) {
            shadowOf(Looper.getMainLooper()).idle();
            Thread.sleep(5);
        }
        assertNotNull("background upload did not finish", result.get());
        return result.get();
    }

    @Test public void uploadsOnceAndChecksExactAlbumAndOwner() throws Exception {
        assertEquals(PhotoAlbumUploader.Result.SUCCESS, send(uploader));
        assertEquals(java.util.Arrays.asList("photos.getUploadServer", "upload", "photos.save"), transport.calls);
        assertEquals("9", transport.saveArgs.get("album_id"));
        assertEquals("123", transport.saveArgs.get("server"));
        assertEquals("[{\"photo\":\"x\"}]", transport.saveArgs.get("photos_list"));
        assertFalse(uploader.isBlocked(9));
        assertNotNull(transport.uploadedFile);
        assertFalse("temporary image must be deleted after success", transport.uploadedFile.exists());
    }

    @Test public void uncertainSaveBlocksRepeatAcrossUploaderInstancesUntilAcknowledged() throws Exception {
        transport.saveFailure = true;
        assertEquals(PhotoAlbumUploader.Result.UNKNOWN, send(uploader));
        assertFalse("temporary image must be deleted after failure", transport.uploadedFile.exists());
        PhotoAlbumUploader replacement = new PhotoAlbumUploader(app, uri -> new ByteArrayInputStream(JPEG), transport);
        assertTrue(replacement.isBlocked(9));
        assertFalse(replacement.upload(URI, 9, ignored -> fail("must not send")));
        assertTrue(replacement.acknowledgeUnknown(9));
        assertFalse(replacement.isBlocked(9));
    }

    @Test public void definiteRejectionIsNotMarkedUnknown() throws Exception {
        transport.saved = new JSONObject("{\"error\":{\"error_code\":7}}");
        assertEquals(PhotoAlbumUploader.Result.REJECTED, send(uploader));
        assertFalse(uploader.isBlocked(9));
    }

    @Test public void malformedSuccessIsUnknownAndBlocksRepeat() throws Exception {
        transport.saved = new JSONObject("{\"response\":[{\"id\":100,\"owner_id\":42,\"album_id\":8}]}");
        assertEquals(PhotoAlbumUploader.Result.UNKNOWN, send(uploader));
        assertTrue(uploader.isBlocked(9));
    }

    @Test public void cannotAcknowledgeOrStartWhileAnotherInstanceIsSaving() throws Exception {
        transport.startedSave = new java.util.concurrent.CountDownLatch(1);
        transport.releaseSave = new java.util.concurrent.CountDownLatch(1);
        AtomicReference<PhotoAlbumUploader.Result> result = new AtomicReference<>();
        assertTrue(uploader.upload(URI, 9, result::set));
        try {
            assertTrue(transport.startedSave.await(10, java.util.concurrent.TimeUnit.SECONDS));
            PhotoAlbumUploader second = new PhotoAlbumUploader(app, uri -> new ByteArrayInputStream(JPEG), transport);
            assertTrue(second.isBlocked(9));
            assertFalse(second.acknowledgeUnknown(9));
            assertFalse(second.upload(URI, 9, ignored -> fail("concurrent upload")));
        } finally { transport.releaseSave.countDown(); }
        long end = System.currentTimeMillis() + 10000;
        while (result.get() == null && System.currentTimeMillis() < end) {
            shadowOf(Looper.getMainLooper()).idle(); Thread.sleep(5);
        }
        assertEquals(PhotoAlbumUploader.Result.SUCCESS, result.get());
    }

    @Test public void accountSwitchBeforeSavePreventsMutation() throws Exception {
        transport.switchOnUpload = true;
        assertEquals(PhotoAlbumUploader.Result.SESSION_CHANGED, send(uploader));
        assertFalse(transport.calls.contains("photos.save"));
        Session.save(app, "synthetic", "42");
        assertFalse(uploader.isBlocked(9));
    }

    @Test public void accountSwitchDuringSaveKeepsOriginalAccountsMarker() throws Exception {
        transport.switchOnSave = true;
        assertEquals(PhotoAlbumUploader.Result.UNKNOWN, send(uploader));
        assertFalse(uploader.isBlocked(9));
        Session.save(app, "synthetic", "42");
        assertTrue(uploader.isBlocked(9));
    }

    @Test public void invalidContentAndUntrustedUrlsNeverReachSave() throws Exception {
        PhotoAlbumUploader bad = new PhotoAlbumUploader(app, uri -> new ByteArrayInputStream(new byte[]{1, 2, 3}), transport);
        assertEquals(PhotoAlbumUploader.Result.INVALID_FILE, send(bad));
        assertTrue(transport.calls.isEmpty());
        assertFalse(PhotoAlbumUploader.allowedUpload(HttpUrl.parse("http://up.vk.com/upload")));
        assertFalse(PhotoAlbumUploader.allowedUpload(HttpUrl.parse("https://vk.com.evil.example/upload")));
        assertFalse(PhotoAlbumUploader.allowedUpload(HttpUrl.parse("https://name@vk.com/upload")));
        assertFalse(PhotoAlbumUploader.allowedUpload(HttpUrl.parse("https://vk.com:444/upload")));
        assertTrue(PhotoAlbumUploader.allowedUpload(HttpUrl.parse("https://up.vk.com/upload")));
        transport.badUrl = true;
        assertEquals(PhotoAlbumUploader.Result.UPLOAD_ERROR, send(uploader));
        assertEquals(java.util.Collections.singletonList("photos.getUploadServer"), transport.calls);
    }

    @Test public void refusesNonContentUriBeforeNetwork() {
        assertFalse(uploader.upload(Uri.parse("file:///private.jpg"), 9, ignored -> fail()));
        assertFalse(uploader.upload(URI, -1, ignored -> fail()));
        assertTrue(transport.calls.isEmpty());
    }

    @Test public void signsDecodedParametersAndEncodesFormSeparately() throws Exception {
        java.util.LinkedHashMap<String, String> values = new java.util.LinkedHashMap<>();
        values.put("v", "5.82"); values.put("lang", "ru"); values.put("https", "1");
        values.put("access_token", "test"); values.put("album_id", "9"); values.put("server", "123");
        values.put("photos_list", "[{\"a\":\"A&B + %25\"}]"); values.put("hash", "abc");
        assertEquals("10ba002fa64ff4232f74a618d7a61f3a",
                PhotoAlbumUploader.HttpTransport.signature("photos.save", values, "secret"));
        okhttp3.FormBody form = new okhttp3.FormBody.Builder().add("photos_list", values.get("photos_list")).build();
        assertEquals(values.get("photos_list"), form.value(0));
        assertFalse(form.encodedValue(0).contains("&"));
        assertFalse(form.encodedValue(0).contains(" "));
    }

    @Test public void streamsAtMostTwentyMiBWithoutTrustingProviderSize() throws Exception {
        PhotoAlbumUploader oversized = new PhotoAlbumUploader(app, uri -> new java.io.InputStream() {
            long remaining = PhotoAlbumUploader.MAX_BYTES + 1;
            @Override public int read() { if (remaining == 0) return -1; remaining--; return 1; }
            @Override public int read(byte[] b, int offset, int length) {
                if (remaining == 0) return -1;
                int n = (int) Math.min(remaining, length);
                java.util.Arrays.fill(b, offset, offset + n, (byte) 1); remaining -= n; return n;
            }
        }, transport);
        assertEquals(PhotoAlbumUploader.Result.TOO_LARGE, send(oversized));
        assertTrue(transport.calls.isEmpty());
        assertFalse(uploader.isBlocked(9));
    }

    private final class FakeTransport implements PhotoAlbumUploader.Transport {
        final List<String> calls = new ArrayList<>();
        Map<String, String> saveArgs;
        File uploadedFile;
        java.util.concurrent.CountDownLatch startedSave, releaseSave;
        boolean saveFailure, switchOnUpload, switchOnSave, badUrl;
        JSONObject saved;
        @Override public JSONObject api(String method, Map<String, String> args, Session.Snapshot snapshot, BooleanSupplier current) throws Exception {
            calls.add(method);
            if (method.equals("photos.getUploadServer")) return new JSONObject().put("response",
                    new JSONObject().put("upload_url", badUrl ? "https://bad.example/x" : "https://up.vk.com/x"));
            saveArgs = new java.util.LinkedHashMap<>(args);
            if (startedSave != null) {
                startedSave.countDown();
                if (!releaseSave.await(10, java.util.concurrent.TimeUnit.SECONDS)) throw new IOException();
            }
            if (saveFailure) throw new IOException();
            if (switchOnSave) Session.save(app, "other-synthetic", "84");
            return saved != null ? saved : new JSONObject("{\"response\":[{\"id\":100,\"owner_id\":42,\"album_id\":9}]}");
        }
        @Override public JSONObject upload(HttpUrl url, File file, String mime, BooleanSupplier current) throws Exception {
            calls.add("upload"); assertEquals("image/jpeg", mime); assertEquals(4, file.length());
            uploadedFile = file;
            if (switchOnUpload) Session.save(app, "other-synthetic", "84");
            return new JSONObject("{\"server\":123,\"photos_list\":\"[{\\\"photo\\\":\\\"x\\\"}]\",\"hash\":\"hash\"}");
        }
    }
}
