package com.vktea.photos;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Matrix;
import android.graphics.RectF;
import android.media.ExifInterface;
import android.net.Uri;

import androidx.core.content.FileProvider;

import java.io.BufferedInputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/** Local, bounded image processing. Call the I/O methods on a background thread. */
final class PhotoEditProcessor {
    static final long MAX_BYTES = 20L * 1024 * 1024;
    static final int MAX_SIDE = 3072;
    static final long MAX_PIXELS = 6L * 1024 * 1024;
    private static final long STALE_AGE_MS = 7L * 24 * 60 * 60 * 1000;
    private static final String DIRECTORY = "album_photo_edits";
    private static final String OUTPUT_PREFIX = "edit-output-";
    private static final String INPUT_PREFIX = "edit-input-";
    private static final Object LOCK = new Object();
    private static final Set<String> ACTIVE = new HashSet<>();

    static final class AnimatedImageException extends IOException {
        AnimatedImageException() { super("Animated images cannot be edited"); }
    }
    static final class Output {
        final File file;
        final Uri uri;
        Output(File file, Uri uri) { this.file = file; this.uri = uri; }
    }

    private PhotoEditProcessor() { }

    /** Reads the provider only once, then decodes and reads EXIF from the same bounded copy. */
    static Bitmap load(Context context, Uri uri) throws IOException {
        if (uri == null || !"content".equals(uri.getScheme())) throw new IOException("Invalid image URI");
        File directory = directory(context);
        cleanup(directory);
        File temp = createTracked(directory, INPUT_PREFIX, ".tmp");
        try {
            try (InputStream input = context.getContentResolver().openInputStream(uri);
                 OutputStream output = new FileOutputStream(temp)) {
                if (input == null) throw new IOException("Cannot open image");
                byte[] buffer = new byte[16384]; long total = 0; int count;
                while ((count = input.read(buffer)) != -1) {
                    if (count == 0) {
                        int value = input.read(); if (value < 0) break;
                        if (total == MAX_BYTES) throw new IOException("Image exceeds limit");
                        output.write(value); total++; continue;
                    }
                    if (count > MAX_BYTES - total) throw new IOException("Image exceeds limit");
                    output.write(buffer, 0, count); total += count;
                }
                if (total == 0) throw new IOException("Empty image");
            }
            rejectAnimation(temp);
            BitmapFactory.Options bounds = new BitmapFactory.Options(); bounds.inJustDecodeBounds = true;
            BitmapFactory.decodeFile(temp.getAbsolutePath(), bounds);
            if (bounds.outWidth <= 0 || bounds.outHeight <= 0) throw new IOException("Invalid image");
            int sample = 1;
            while (((long) bounds.outWidth + sample - 1) / sample > MAX_SIDE
                    || ((long) bounds.outHeight + sample - 1) / sample > MAX_SIDE
                    || (((long) bounds.outWidth + sample - 1) / sample)
                    * (((long) bounds.outHeight + sample - 1) / sample) > MAX_PIXELS) {
                if (sample >= (1 << 29)) throw new IOException("Invalid image dimensions");
                sample *= 2;
            }
            int orientation;
            try { orientation = new ExifInterface(temp.getAbsolutePath()).getAttributeInt(ExifInterface.TAG_ORIENTATION, ExifInterface.ORIENTATION_NORMAL); }
            catch (IOException ignored) { orientation = ExifInterface.ORIENTATION_NORMAL; }
            BitmapFactory.Options options = new BitmapFactory.Options(); options.inSampleSize = sample;
            options.inPreferredConfig = Bitmap.Config.ARGB_8888;
            Bitmap bitmap = BitmapFactory.decodeFile(temp.getAbsolutePath(), options);
            if (bitmap == null) throw new IOException("Cannot decode image");
            try {
                Matrix matrix = orientationMatrix(orientation);
                if (matrix.isIdentity()) return bitmap;
                Bitmap oriented = Bitmap.createBitmap(bitmap, 0, 0, bitmap.getWidth(), bitmap.getHeight(), matrix, true);
                if (oriented != bitmap) bitmap.recycle();
                return oriented;
            } catch (RuntimeException | OutOfMemoryError error) {
                bitmap.recycle(); throw new IOException("Cannot orient image", error);
            }
        } catch (OutOfMemoryError error) { throw new IOException("Image is too large to edit", error); }
        finally { discard(temp); }
    }

    /** Crop coordinates refer to the displayed image after clockwise rotation. */
    static Bitmap transform(Bitmap source, int clockwiseDegrees, RectF normalizedCrop) throws IOException {
        if (source == null || source.isRecycled() || normalizedCrop == null
                || clockwiseDegrees % 90 != 0 || !finite(normalizedCrop.left) || !finite(normalizedCrop.top)
                || !finite(normalizedCrop.right) || !finite(normalizedCrop.bottom)
                || normalizedCrop.left < 0 || normalizedCrop.top < 0 || normalizedCrop.right > 1 || normalizedCrop.bottom > 1
                || normalizedCrop.right <= normalizedCrop.left || normalizedCrop.bottom <= normalizedCrop.top)
            throw new IOException("Invalid crop");
        int angle = ((clockwiseDegrees % 360) + 360) % 360;
        Bitmap rotated = source;
        try {
            if (angle != 0) {
                Matrix matrix = new Matrix(); matrix.setRotate(angle);
                rotated = Bitmap.createBitmap(source, 0, 0, source.getWidth(), source.getHeight(), matrix, true);
            }
            int width = rotated.getWidth(), height = rotated.getHeight();
            int left = Math.max(0, Math.min(width - 1, (int) Math.floor(normalizedCrop.left * width)));
            int top = Math.max(0, Math.min(height - 1, (int) Math.floor(normalizedCrop.top * height)));
            int right = Math.max(left + 1, Math.min(width, (int) Math.ceil(normalizedCrop.right * width)));
            int bottom = Math.max(top + 1, Math.min(height, (int) Math.ceil(normalizedCrop.bottom * height)));
            Bitmap result = Bitmap.createBitmap(rotated, left, top, right - left, bottom - top);
            if (result == source) {
                result = source.copy(Bitmap.Config.ARGB_8888, false);
                if (result == null) throw new IOException("Cannot copy image");
            }
            if (rotated != source && rotated != result) rotated.recycle();
            return result;
        } catch (RuntimeException | OutOfMemoryError error) {
            if (rotated != source && !rotated.isRecycled()) rotated.recycle();
            throw new IOException("Cannot crop image", error);
        }
    }

    /** Returns an app-private FileProvider URI. PNG preserves alpha; JPEG drops private metadata. */
    static Output write(Context context, Bitmap bitmap) throws IOException {
        if (bitmap == null || bitmap.isRecycled()) throw new IOException("Invalid image");
        File dir = directory(context); cleanup(dir);
        boolean png = bitmap.hasAlpha();
        File file = createTracked(dir, OUTPUT_PREFIX, png ? ".png" : ".jpg");
        try {
            try (OutputStream output = new LimitedOutput(new FileOutputStream(file), MAX_BYTES)) {
                if (!bitmap.compress(png ? Bitmap.CompressFormat.PNG : Bitmap.CompressFormat.JPEG, 92, output))
                    throw new IOException("Cannot encode image");
            }
            Uri uri = FileProvider.getUriForFile(context, context.getPackageName() + ".photo-edit-files", file);
            return new Output(file, uri);
        } catch (IOException | RuntimeException | OutOfMemoryError error) {
            discard(file); throw new IOException("Cannot save edited image", error);
        }
    }

    static void delete(Output output) { if (output != null) discard(output.file); }

    /** Never deletes arbitrary content-provider data: only our generated app-private files. */
    static boolean deleteOwned(Context context, Uri uri) {
        File candidate = ownedFile(context, uri);
        if (candidate == null) return false;
        synchronized (LOCK) {
            ACTIVE.remove(candidate.getAbsolutePath());
            return !candidate.exists() || candidate.delete();
        }
    }

    static boolean isOwned(Context context, Uri uri) {
        File file = ownedFile(context, uri);
        return file != null && file.isFile();
    }

    private static File ownedFile(Context context, Uri uri) {
        if (uri == null || !"content".equals(uri.getScheme())
                || !(context.getPackageName() + ".photo-edit-files").equals(uri.getAuthority())) return null;
        List<String> segments = uri.getPathSegments();
        if (segments.size() != 2 || !DIRECTORY.equals(segments.get(0))) return null;
        String name = segments.get(1);
        if (!name.startsWith(OUTPUT_PREFIX) || !(name.endsWith(".png") || name.endsWith(".jpg"))) return null;
        try {
            File dir = directory(context).getCanonicalFile(), candidate = new File(dir, name).getCanonicalFile();
            return dir.equals(candidate.getParentFile()) ? candidate : null;
        } catch (IOException | SecurityException error) { return null; }
    }

    static Matrix orientationMatrix(int orientation) {
        Matrix matrix = new Matrix();
        switch (orientation) {
            case ExifInterface.ORIENTATION_FLIP_HORIZONTAL: matrix.setScale(-1, 1); break;
            case ExifInterface.ORIENTATION_ROTATE_180: matrix.setRotate(180); break;
            case ExifInterface.ORIENTATION_FLIP_VERTICAL: matrix.setScale(1, -1); break;
            case ExifInterface.ORIENTATION_TRANSPOSE: matrix.setRotate(90); matrix.postScale(-1, 1); break;
            case ExifInterface.ORIENTATION_ROTATE_90: matrix.setRotate(90); break;
            case ExifInterface.ORIENTATION_TRANSVERSE: matrix.setRotate(270); matrix.postScale(-1, 1); break;
            case ExifInterface.ORIENTATION_ROTATE_270: matrix.setRotate(270); break;
            default: break;
        }
        return matrix;
    }

    private static boolean finite(float value) { return !Float.isNaN(value) && !Float.isInfinite(value); }
    private static File directory(Context context) throws IOException {
        File dir = new File(context.getCacheDir(), DIRECTORY);
        if (!dir.isDirectory() && !dir.mkdirs() && !dir.isDirectory()) throw new IOException("No image cache");
        return dir.getCanonicalFile();
    }
    private static File createTracked(File directory, String prefix, String suffix) throws IOException {
        synchronized (LOCK) {
            File file = File.createTempFile(prefix, suffix, directory).getCanonicalFile();
            ACTIVE.add(file.getAbsolutePath()); return file;
        }
    }
    private static void discard(File file) {
        if (file == null) return;
        synchronized (LOCK) { ACTIVE.remove(file.getAbsolutePath()); file.delete(); }
    }
    private static void cleanup(File dir) {
        synchronized (LOCK) {
            File[] files = dir.listFiles(); if (files == null) return;
            long cutoff = System.currentTimeMillis() - STALE_AGE_MS;
            for (File file : files) {
                String name = file.getName();
                if ((name.startsWith(INPUT_PREFIX) || name.startsWith(OUTPUT_PREFIX))
                        && file.isFile() && file.lastModified() < cutoff && !ACTIVE.contains(file.getAbsolutePath())) file.delete();
            }
        }
    }

    private static void rejectAnimation(File file) throws IOException {
        try (InputStream in = new BufferedInputStream(new FileInputStream(file))) {
            byte[] header = new byte[12]; int size = 0, read;
            while (size < header.length && (read = in.read(header, size, header.length - size)) > 0) size += read;
            if (size >= 6 && header[0] == 'G' && header[1] == 'I' && header[2] == 'F') throw new AnimatedImageException();
            if (size == 12 && header[0] == 'R' && header[1] == 'I' && header[2] == 'F' && header[3] == 'F'
                    && header[8] == 'W' && header[9] == 'E' && header[10] == 'B' && header[11] == 'P') {
                while (true) {
                    byte[] chunk = readExactly(in, 8); if (chunk == null) break;
                    long length = little32(chunk, 4);
                    if (length > MAX_BYTES) throw new IOException("Invalid WebP");
                    if (chunk[0] == 'A' && chunk[1] == 'N' && chunk[2] == 'I' && (chunk[3] == 'M' || chunk[3] == 'F')) throw new AnimatedImageException();
                    if (chunk[0] == 'V' && chunk[1] == 'P' && chunk[2] == '8' && chunk[3] == 'X' && length >= 1) {
                        int flags = in.read(); if (flags < 0) throw new IOException("Invalid WebP");
                        if ((flags & 2) != 0) throw new AnimatedImageException();
                        skipExactly(in, length - 1 + (length & 1));
                    } else skipExactly(in, length + (length & 1));
                }
            } else if (size == 12 && (header[0] & 255) == 137 && header[1] == 'P' && header[2] == 'N' && header[3] == 'G') {
                // First four bytes of the first chunk length are already in header[8..11].
                long length = big32(header, 8);
                while (true) {
                    if (length > MAX_BYTES) throw new IOException("Invalid PNG");
                    byte[] type = readExactly(in, 4); if (type == null) throw new IOException("Invalid PNG");
                    if (type[0] == 'a' && type[1] == 'c' && type[2] == 'T' && type[3] == 'L') throw new AnimatedImageException();
                    if (type[0] == 'I' && type[1] == 'D' && type[2] == 'A' && type[3] == 'T') break;
                    skipExactly(in, length + 4);
                    byte[] next = readExactly(in, 4); if (next == null) throw new IOException("Invalid PNG");
                    length = big32(next, 0);
                }
            }
        }
    }
    private static byte[] readExactly(InputStream in, int size) throws IOException {
        byte[] result = new byte[size]; int pos = 0, n;
        while (pos < size && (n = in.read(result, pos, size - pos)) != -1) pos += n;
        if (pos == 0) return null;
        if (pos != size) throw new IOException("Truncated image");
        return result;
    }
    private static void skipExactly(InputStream in, long count) throws IOException {
        while (count > 0) { long skipped = in.skip(count); if (skipped > 0) count -= skipped; else if (in.read() < 0) throw new IOException("Truncated image"); else count--; }
    }
    private static long little32(byte[] b, int i) { return (b[i] & 255L) | (b[i+1] & 255L) << 8 | (b[i+2] & 255L) << 16 | (b[i+3] & 255L) << 24; }
    private static long big32(byte[] b, int i) { return (b[i] & 255L) << 24 | (b[i+1] & 255L) << 16 | (b[i+2] & 255L) << 8 | (b[i+3] & 255L); }

    private static final class LimitedOutput extends OutputStream {
        private final OutputStream delegate; private final long maximum; private long count;
        LimitedOutput(OutputStream delegate, long maximum) { this.delegate = delegate; this.maximum = maximum; }
        @Override public void write(int value) throws IOException { if (count == maximum) throw new IOException("Image exceeds limit"); delegate.write(value); count++; }
        @Override public void write(byte[] value, int offset, int length) throws IOException { if (length > maximum - count) throw new IOException("Image exceeds limit"); delegate.write(value, offset, length); count += length; }
        @Override public void flush() throws IOException { delegate.flush(); }
        @Override public void close() throws IOException { delegate.close(); }
    }
}
