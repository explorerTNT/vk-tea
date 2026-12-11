package com.vktea.audio;

import android.content.Context;
import android.content.SharedPreferences;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Color;
import android.net.Uri;
import android.os.Handler;
import android.os.Looper;

import androidx.annotation.Nullable;
import androidx.core.graphics.ColorUtils;
import androidx.media3.common.MediaItem;
import androidx.media3.common.MediaMetadata;
import androidx.media3.common.Player;

import com.vktea.ui.AppearanceSettings;
import com.vktea.ui.CoffeePalette;

import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Objects;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;

/** Derives an ephemeral palette from the current track only; never fetches a network URI. */
public final class CoverThemeController implements AutoCloseable {
    private static final int MAX_BYTES = 8 * 1024 * 1024;
    private final Context app;
    private final Player player;
    private final Handler main = new Handler(Looper.getMainLooper());
    private final ExecutorService worker = Executors.newSingleThreadExecutor();
    private final SharedPreferences preferences;
    private final SharedPreferences.OnSharedPreferenceChangeListener preferenceListener = (p, key) -> {
        if (AppearanceSettings.KEY_COVER_THEME.equals(key)) main.post(this::update);
    };
    @Nullable private Future<?> task;
    private long generation;
    private String previousId = "";
    @Nullable private Uri previousUri;
    private int previousHash;
    private boolean previousSet, closed;
    private String vkMediaId = "";
    @Nullable private byte[] vkBytes;

    public CoverThemeController(Context context, Player player) {
        this.app = context.getApplicationContext();
        this.player = player;
        preferences = app.getSharedPreferences("appearance", Context.MODE_PRIVATE);
        preferences.registerOnSharedPreferenceChangeListener(preferenceListener);
    }

    /** Called on the main thread by the service when track metadata or the setting changes. */
    public void update() {
        if (closed) return;
        MediaItem current = player.getCurrentMediaItem();
        String id = current == null ? "" : current.mediaId;
        MediaMetadata metadata = current == null ? MediaMetadata.EMPTY : player.getMediaMetadata();
        byte[] embedded = metadata.artworkData;
        Uri uri = metadata.artworkUri;
        if (!vkMediaId.equals(id)) { vkMediaId = ""; vkBytes = null; }
        if ((embedded == null || embedded.length == 0) && (uri == null || !"content".equals(uri.getScheme()))
                && vkMediaId.equals(id)) embedded = vkBytes;
        boolean localUri = uri != null && "content".equals(uri.getScheme());
        if (!AppearanceSettings.isCoverThemeEnabled(app) || current == null
                || ((embedded == null || embedded.length == 0) && !localUri)
                || (embedded != null && embedded.length > MAX_BYTES)) {
            cancel(); previousSet = false; AppearanceSettings.publishCoverPalette(app, null); return;
        }
        int hash = embedded == null ? 0 : Arrays.hashCode(embedded);
        if (previousSet && id.equals(previousId) && Objects.equals(uri, previousUri) && hash == previousHash) return;
        previousSet = true; previousId = id; previousUri = uri; previousHash = hash;
        cancel();
        long request = generation;
        byte[] snapshot = embedded == null ? null : embedded.clone();
        Uri local = localUri ? uri : null;
        task = worker.submit(() -> {
            CoffeePalette palette = derive(read(snapshot, local));
            main.post(() -> {
                if (!closed && request == generation && AppearanceSettings.isCoverThemeEnabled(app))
                    AppearanceSettings.publishCoverPalette(app, palette);
            });
        });
    }

    /** Optional in-memory VK artwork supplied by a trusted, session-aware loader. */
    public void acceptVkArtwork(String mediaId, @Nullable byte[] bytes) {
        if (closed || mediaId == null || player.getCurrentMediaItem() == null
                || !mediaId.equals(player.getCurrentMediaItem().mediaId)) return;
        vkMediaId = mediaId;
        vkBytes = bytes == null || bytes.length == 0 || bytes.length > MAX_BYTES ? null : bytes.clone();
        previousSet = false;
        update();
    }

    @Nullable private byte[] read(@Nullable byte[] bytes, @Nullable Uri uri) {
        if (bytes != null && bytes.length > 0) return bytes.length <= MAX_BYTES ? bytes : null;
        if (uri == null) return null;
        try (InputStream input = app.getContentResolver().openInputStream(uri);
             ByteArrayOutputStream output = new ByteArrayOutputStream()) {
            if (input == null) return null;
            byte[] buffer = new byte[8192]; int n;
            while ((n = input.read(buffer)) != -1) {
                if (Thread.currentThread().isInterrupted() || output.size() + n > MAX_BYTES) return null;
                output.write(buffer, 0, n);
            }
            return output.toByteArray();
        } catch (Exception failure) { return null; }
    }

    @Nullable public static CoffeePalette derive(@Nullable byte[] bytes) {
        if (bytes == null || bytes.length == 0 || bytes.length > MAX_BYTES) return null;
        Bitmap bitmap = null, sample = null;
        try {
            BitmapFactory.Options bounds = new BitmapFactory.Options(); bounds.inJustDecodeBounds = true;
            BitmapFactory.decodeByteArray(bytes, 0, bytes.length, bounds);
            if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null;
            BitmapFactory.Options options = new BitmapFactory.Options(); options.inSampleSize = 1;
            while (Math.max(bounds.outWidth, bounds.outHeight) / options.inSampleSize > 256) options.inSampleSize *= 2;
            bitmap = BitmapFactory.decodeByteArray(bytes, 0, bytes.length, options);
            if (bitmap == null) return null;
            sample = Bitmap.createScaledBitmap(bitmap, 48, 48, true);
            float[] bins = new float[24]; float sumSaturation = 0, weight = 0; float[] hsv = new float[3];
            for (int y = 0; y < sample.getHeight(); y++) for (int x = 0; x < sample.getWidth(); x++) {
                int color = sample.getPixel(x, y); if (Color.alpha(color) < 128) continue;
                Color.colorToHSV(color, hsv);
                float w = Math.max(.05f, hsv[1]) * Math.max(.15f, hsv[2]);
                bins[Math.min(23, (int) (hsv[0] / 15))] += w;
                sumSaturation += hsv[1]; weight++;
            }
            if (weight == 0) return null;
            int best = 0; for (int i = 1; i < bins.length; i++) if (bins[i] > bins[best]) best = i;
            float hue = best * 15f + 7.5f;
            float saturation = sumSaturation / weight < .1f ? .04f : .45f;
            int brand = hsv(hue, saturation * .55f, .14f);
            int root = hsv(hue, saturation * .42f, .075f);
            int card = hsv(hue, saturation * .48f, .14f);
            int incoming = hsv(hue, saturation * .52f, .18f);
            int outgoing = hsv(hue, saturation * .65f, .26f);
            int accent = hsv(hue, saturation, .98f);
            while (ColorUtils.calculateContrast(accent, card) < 4.5
                    || ColorUtils.calculateContrast(accent, incoming) < 4.5
                    || ColorUtils.calculateContrast(accent, outgoing) < 4.5)
                accent = ColorUtils.blendARGB(accent, Color.WHITE, .12f);
            Map<String, Integer> colors = new LinkedHashMap<>();
            colors.put("brand", brand); colors.put("statusbar", brand); colors.put("root_background", root);
            colors.put("card_background", card); colors.put("main_text", 0xfff9f6fc);
            colors.put("summary_text", 0xffc7c0cc); colors.put("accent", accent);
            colors.put("divider", hsv(hue, saturation * .35f, .28f));
            colors.put("message_buble", incoming); colors.put("message_buble_active", outgoing);
            CoffeePalette palette = CoffeePalette.create("cover", "Cover", colors);
            return palette.hasReadableChrome() && palette.hasReadableContent() ? palette : null;
        } catch (Exception | OutOfMemoryError failure) { return null; }
        finally { if (sample != null && sample != bitmap) sample.recycle(); if (bitmap != null) bitmap.recycle(); }
    }

    private static int hsv(float hue, float saturation, float value) {
        return Color.HSVToColor(new float[]{hue, saturation, value});
    }

    private void cancel() { generation++; if (task != null) { task.cancel(true); task = null; } }
    @Override public void close() {
        if (closed) return;
        closed = true; cancel(); preferences.unregisterOnSharedPreferenceChangeListener(preferenceListener);
        vkBytes = null; worker.shutdownNow(); AppearanceSettings.publishCoverPalette(app, null);
    }
}
