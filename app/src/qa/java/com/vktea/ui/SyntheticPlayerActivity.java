package com.vktea.ui;

import android.content.Context;
import android.content.ContextWrapper;
import android.content.SharedPreferences;
import android.net.Uri;
import android.os.Bundle;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.LinearGradient;
import android.graphics.Paint;
import android.graphics.Shader;
import androidx.media3.common.MediaItem;
import androidx.media3.common.MediaMetadata;
import androidx.media3.exoplayer.ExoPlayer;
import androidx.media3.session.MediaController;
import androidx.media3.session.MediaSession;
import com.google.common.util.concurrent.ListenableFuture;
import com.vktea.auth.Session;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Proxy;
import java.io.ByteArrayOutputStream;

/** Real player screen attached to a local, never-prepared synthetic media item. */
public final class SyntheticPlayerActivity extends AudioPlayerActivity {
    private ExoPlayer player;
    private MediaSession session;

    @Override protected void attachBaseContext(Context base) {
        super.attachBaseContext(new ContextWrapper(base) {
            @Override public SharedPreferences getSharedPreferences(String name, int mode) {
                SharedPreferences real = super.getSharedPreferences(name, mode);
                if (!"appearance".equals(name)) return real;
                return (SharedPreferences) Proxy.newProxyInstance(SharedPreferences.class.getClassLoader(),
                        new Class<?>[]{SharedPreferences.class}, (proxy, method, args) -> {
                            if ("getBoolean".equals(method.getName()) && args != null && "style_b".equals(args[0])) return true;
                            try { return method.invoke(real, args); }
                            catch (InvocationTargetException failure) { throw failure.getCause(); }
                        });
            }
        });
    }

    @Override protected void onCreate(Bundle state) {
        if (state == null) Session.save(this, "synthetic-only", "1");
        player = new ExoPlayer.Builder(this).build();
        player.setMediaItem(new MediaItem.Builder().setMediaId("synthetic-qa")
                .setUri(Uri.parse("asset:///synthetic-qa-not-opened"))
                .setMediaMetadata(new MediaMetadata.Builder().setTitle("Golden Hour").setArtist("Luna Hayes")
                        .setArtworkData(syntheticArtwork(), MediaMetadata.PICTURE_TYPE_FRONT_COVER).build())
                .build());
        session = new MediaSession.Builder(this, player).build();
        super.onCreate(state);
    }

    @Override protected ListenableFuture<MediaController> connectController(MediaController.Listener listener) {
        return new MediaController.Builder(this, session.getToken()).setListener(listener).buildAsync();
    }

    @Override protected void onDestroy() {
        super.onDestroy();
        if (session != null) session.release();
        if (player != null) player.release();
    }

    /** Small generated fixture, not user content; no remote image is requested. */
    private static byte[] syntheticArtwork() {
        Bitmap bitmap = Bitmap.createBitmap(256, 256, Bitmap.Config.ARGB_8888);
        Canvas canvas = new Canvas(bitmap);
        Paint paint = new Paint();
        paint.setShader(new LinearGradient(0, 0, 0, 256,
                new int[]{0xff241a39, 0xffdb724c, 0xff21172a}, null, Shader.TileMode.CLAMP));
        canvas.drawRect(0, 0, 256, 256, paint);
        paint.setShader(null); paint.setColor(0xff211925);
        for (int x = 0; x < 256; x += 24) canvas.drawRect(x, 180 - x % 45, x + 17, 256, paint);
        ByteArrayOutputStream output = new ByteArrayOutputStream();
        bitmap.compress(Bitmap.CompressFormat.PNG, 100, output);
        bitmap.recycle();
        return output.toByteArray();
    }
}
