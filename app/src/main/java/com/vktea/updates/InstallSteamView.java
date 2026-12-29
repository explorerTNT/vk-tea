package com.vktea.updates;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.RectF;
import android.os.SystemClock;
import android.util.AttributeSet;
import android.view.View;

import androidx.annotation.Nullable;

import com.vktea.R;

/**
 * Заварник с паром, как на сайте приложения. Пар движется по часам, а не по кадрам аниматора,
 * поэтому рисование можно проверить в тестах, просто сдвинув время.
 */
public final class InstallSteamView extends View {
    /** Один круг пара от носика до исчезновения. */
    static final long PERIOD_MILLIS = 2400;
    private static final int PUFFS = 3;
    /** Пара хватает 30 кадров в секунду: движение медленное, а задержка между кадрами не гоняет очередь сообщений вхолостую. */
    private static final long FRAME_MILLIS = 32;

    private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Path spout = new Path();
    private final RectF body = new RectF();
    private final RectF lid = new RectF();
    private final RectF handle = new RectF();
    private final Runnable frame = new Runnable() {
        @Override public void run() {
            invalidate();
            if (running) postDelayed(this, FRAME_MILLIS);
        }
    };
    private int teapotColor;
    private int steamColor;
    private long startedAt;
    private boolean running;

    public InstallSteamView(Context context, @Nullable AttributeSet attributes) {
        super(context, attributes);
        teapotColor = 0xFFFFFFFF;
        // Цвет пара светлее фирменного синего, чтобы он читался на тёмном фоне в обеих темах.
        steamColor = lighten(androidx.core.content.ContextCompat.getColor(context, R.color.vk_blue));
    }

    /** Запускает бесконечное движение пара. */
    public void start() {
        if (running) return;
        running = true;
        startedAt = SystemClock.uptimeMillis();
        postDelayed(frame, FRAME_MILLIS);
    }

    public void stop() {
        running = false;
        removeCallbacks(frame);
    }

    public boolean isRunning() { return running; }

    /** Доля круга пара от 0 до 1; в покое пар стоит у носика. */
    float phase() {
        if (!running) return 0f;
        return ((SystemClock.uptimeMillis() - startedAt) % PERIOD_MILLIS) / (float) PERIOD_MILLIS;
    }

    @Override protected void onDetachedFromWindow() {
        stop();
        super.onDetachedFromWindow();
    }

    @Override protected void onDraw(@Nullable Canvas canvas) {
        drawFrame(canvas, phase());
    }

    /** Рисует заварник и пар в момент {@code phase}; отделён от жизненного цикла для тестов. */
    void drawFrame(@Nullable Canvas canvas, float phase) {
        if (canvas == null) return;
        float side = Math.min(getWidth(), getHeight());
        if (side <= 0) return;
        float cx = getWidth() / 2f;
        float top = getHeight() / 2f - side * 0.10f;

        paint.setStyle(Paint.Style.FILL);
        paint.setColor(teapotColor);
        body.set(cx - side * 0.32f, top + side * 0.02f, cx + side * 0.32f, top + side * 0.46f);
        canvas.drawRoundRect(body, side * 0.14f, side * 0.14f, paint);
        lid.set(cx - side * 0.20f, top - side * 0.06f, cx + side * 0.20f, top + side * 0.04f);
        canvas.drawRoundRect(lid, side * 0.04f, side * 0.04f, paint);
        canvas.drawCircle(cx, top - side * 0.09f, side * 0.035f, paint);
        spout.reset();
        spout.moveTo(cx + side * 0.30f, top + side * 0.08f);
        spout.lineTo(cx + side * 0.50f, top - side * 0.04f);
        spout.lineTo(cx + side * 0.50f, top + side * 0.04f);
        spout.lineTo(cx + side * 0.30f, top + side * 0.20f);
        spout.close();
        canvas.drawPath(spout, paint);
        paint.setStyle(Paint.Style.STROKE);
        paint.setStrokeWidth(side * 0.035f);
        paint.setStrokeCap(Paint.Cap.ROUND);
        handle.set(cx - side * 0.50f, top + side * 0.06f, cx - side * 0.26f, top + side * 0.40f);
        canvas.drawArc(handle, 90f, 180f, false, paint);

        // Три струйки идут со сдвигом на треть круга: пар не прерывается.
        paint.setStyle(Paint.Style.FILL);
        paint.setColor(steamColor);
        for (int puff = 0; puff < PUFFS; puff++) {
            float t = (phase + puff / (float) PUFFS) % 1f;
            float x = cx + (float) Math.sin((t + puff * 0.4f) * Math.PI * 2) * side * 0.06f;
            float y = top - side * 0.14f - t * side * 0.34f;
            paint.setAlpha(Math.round((1f - t) * 220));
            canvas.drawCircle(x, y, side * (0.025f + 0.04f * t), paint);
        }
        paint.setAlpha(255);
    }

    private static int lighten(int color) {
        int red = Math.min(255, ((color >> 16) & 255) + 96);
        int green = Math.min(255, ((color >> 8) & 255) + 96);
        int blue = Math.min(255, (color & 255) + 96);
        return (0xD9 << 24) | (red << 16) | (green << 8) | blue;
    }
}
