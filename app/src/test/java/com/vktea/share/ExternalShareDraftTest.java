package com.vktea.share;

import static org.junit.Assert.*;
import static org.robolectric.Shadows.shadowOf;

import android.content.ClipData;
import android.content.Context;
import android.content.ContextWrapper;
import android.content.Intent;
import android.content.pm.ApplicationInfo;
import android.content.pm.PackageManager;
import android.content.pm.ProviderInfo;
import android.net.Uri;

import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.annotation.Config;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileOutputStream;
import java.util.UUID;

@RunWith(RobolectricTestRunner.class)
@Config(sdk = 28)
public class ExternalShareDraftTest {
    private final Context context = RuntimeEnvironment.getApplication();

    @Test public void plainTextPreservesContentsAndDoesNotNeedImages() throws Exception {
        Intent intent = new Intent(Intent.ACTION_SEND).setType("text/plain")
                .putExtra(Intent.EXTRA_TEXT, "  hello\nworld  ");
        ExternalShareDraft draft = ExternalShareDraft.parse(context, intent);
        assertEquals("  hello\nworld  ", draft.text());
        assertEquals(0, draft.imageCount());
        try (ExternalShareDraft.Copied copy = draft.copyToCache(context)) {
            assertEquals(draft.text(), copy.text());
            assertTrue(copy.files().isEmpty());
        }
    }

    @Test public void rejectsFileAndPrivateAppProviderUris() throws Exception {
        assertInvalidImage(Uri.parse("file:///data/data/example/private"));
        assertInvalidImage(Uri.parse("content://" + context.getPackageName() + ".photo-files/photo/private"));
    }

    @Test public void requiresAnExplicitGrantForExternalProvider() throws Exception {
        ProviderInfo provider = new ProviderInfo();
        provider.authority = "other.share.provider";
        provider.packageName = "other.share";
        provider.name = "OtherProvider";
        provider.applicationInfo = new ApplicationInfo();
        provider.applicationInfo.packageName = provider.packageName;
        provider.applicationInfo.uid = context.getApplicationInfo().uid + 1;
        shadowOf(context.getPackageManager()).addOrUpdateProvider(provider);
        Uri uri = Uri.parse("content://other.share.provider/photo");
        Intent intent = new Intent(Intent.ACTION_SEND).setType("image/png").putExtra(Intent.EXTRA_STREAM, uri);
        Context denied = permissionContext(false);
        try {
            ExternalShareDraft.parse(denied, intent);
            fail("An accessible-looking URI without a grant must be rejected");
        } catch (ExternalShareDraft.ShareException expected) {
            assertEquals(ExternalShareDraft.Error.UNAVAILABLE, expected.code());
        }
        assertEquals(1, ExternalShareDraft.parse(permissionContext(true), intent).imageCount());
    }

    private Context permissionContext(boolean granted) {
        return new ContextWrapper(context) {
            @Override public int checkUriPermission(Uri uri, int pid, int uid, int modeFlags) {
                assertEquals(Intent.FLAG_GRANT_READ_URI_PERMISSION, modeFlags);
                return granted ? PackageManager.PERMISSION_GRANTED : PackageManager.PERMISSION_DENIED;
            }
        };
    }

    @Test public void textClipUriIsOnlyPreviewAndIsNeverCopied() throws Exception {
        Intent intent = new Intent(Intent.ACTION_SEND).setType("text/plain")
                .putExtra(Intent.EXTRA_TEXT, "hello");
        intent.setClipData(ClipData.newRawUri("image", Uri.parse("file:///private")));
        ExternalShareDraft draft = ExternalShareDraft.parse(context, intent);
        assertEquals("hello", draft.text());
        assertEquals(0, draft.imageCount());
    }

    @Test public void textCanComeFromClipDataWithoutExtra() throws Exception {
        Intent intent = new Intent(Intent.ACTION_SEND).setType("text/plain");
        intent.setClipData(ClipData.newPlainText("label", "shared text"));
        assertEquals("shared text", ExternalShareDraft.parse(context, intent).text());
    }

    @Test public void boundedCopyHandlesExactLimitAndRejectsOverflow() throws Exception {
        byte[] bytes = {1, 2, 3, 4};
        ByteArrayOutputStream result = new ByteArrayOutputStream();
        assertEquals(4, ExternalShareDraft.copyLimited(new ByteArrayInputStream(bytes), result, 4));
        assertArrayEquals(bytes, result.toByteArray());
        try {
            ExternalShareDraft.copyLimited(new ByteArrayInputStream(bytes), new ByteArrayOutputStream(), 3);
            fail("Oversized files must not be accepted");
        } catch (ExternalShareDraft.ShareException expected) {
            assertEquals(ExternalShareDraft.Error.TOO_LARGE, expected.code());
        }
    }

    @Test public void recognisesOnlyJpegAndPngSignatures() throws Exception {
        assertTrue(ExternalShareDraft.supportedImage(new ByteArrayInputStream(
                new byte[]{(byte) 0xff, (byte) 0xd8, (byte) 0xff, 1})));
        assertTrue(ExternalShareDraft.supportedImage(new ByteArrayInputStream(
                new byte[]{(byte) 0x89, 0x50, 0x4e, 0x47, 0x0d, 0x0a, 0x1a, 0x0a})));
        assertFalse(ExternalShareDraft.supportedImage(new ByteArrayInputStream(
                new byte[]{0x47, 0x49, 0x46, 0x38})));
        assertFalse(ExternalShareDraft.supportedImage(new ByteArrayInputStream(new byte[]{(byte) 0xff})));
    }

    @Test public void staleCleanupPreservesFreshForeignAndActiveDrafts() throws Exception {
        File root = File.createTempFile("external-share-test-", "", context.getCacheDir());
        assertTrue(root.delete());
        assertTrue(root.mkdir());
        long now = System.currentTimeMillis();
        long old = now - 2L * 24 * 60 * 60 * 1000;
        File stale = new File(root, "external-share-" + UUID.randomUUID());
        File fresh = new File(root, "external-share-" + UUID.randomUUID());
        File foreign = new File(root, "external-share-not-a-uuid");
        File mixed = new File(root, "external-share-" + UUID.randomUUID());
        File recentFileDir = new File(root, "external-share-" + UUID.randomUUID());
        assertTrue(stale.mkdir()); assertTrue(fresh.mkdir()); assertTrue(foreign.mkdir());
        assertTrue(mixed.mkdir()); assertTrue(recentFileDir.mkdir());
        File oldFile = new File(stale, UUID.randomUUID().toString());
        File unknownFile = new File(mixed, "other-file");
        File recentFile = new File(recentFileDir, UUID.randomUUID().toString());
        try (FileOutputStream out = new FileOutputStream(oldFile)) { out.write(1); }
        try (FileOutputStream out = new FileOutputStream(unknownFile)) { out.write(1); }
        try (FileOutputStream out = new FileOutputStream(recentFile)) { out.write(1); }
        assertTrue(oldFile.setLastModified(old));
        assertTrue(stale.setLastModified(old)); assertTrue(foreign.setLastModified(old));
        assertTrue(mixed.setLastModified(old)); assertTrue(recentFileDir.setLastModified(old));

        Context isolated = new ContextWrapper(context) {
            @Override public File getCacheDir() { return root; }
        };
        ExternalShareDraft.Copied active = ExternalShareDraft.parse(isolated,
                new Intent(Intent.ACTION_SEND).setType("text/plain")
                        .putExtra(Intent.EXTRA_TEXT, "text")).copyToCache(isolated);
        try {
            File activeDirectory = null;
            for (File entry : root.listFiles()) {
                if (!entry.equals(stale) && !entry.equals(fresh) && !entry.equals(foreign)
                        && !entry.equals(mixed) && !entry.equals(recentFileDir)) activeDirectory = entry;
            }
            assertNotNull(activeDirectory);
            ExternalShareDraft.cleanupStale(root, now);
            assertFalse(stale.exists());
            assertTrue(fresh.exists()); assertTrue(foreign.exists());
            assertTrue(mixed.exists()); assertTrue(recentFileDir.exists());
            // Even a future clock must not reap an in-process active draft.
            ExternalShareDraft.cleanupStale(root, now + 3L * 24 * 60 * 60 * 1000);
            assertTrue(activeDirectory.exists());
        } finally {
            active.close();
            unknownFile.delete(); recentFile.delete();
            fresh.delete(); foreign.delete(); mixed.delete(); recentFileDir.delete(); root.delete();
        }
    }

    private void assertInvalidImage(Uri uri) throws Exception {
        Intent intent = new Intent(Intent.ACTION_SEND).setType("image/png")
                .putExtra(Intent.EXTRA_STREAM, uri);
        try {
            ExternalShareDraft.parse(context, intent);
            fail("Unexpected URI accepted");
        } catch (ExternalShareDraft.ShareException expected) {
            assertEquals(ExternalShareDraft.Error.INVALID_CONTENT, expected.code());
        }
    }
}
