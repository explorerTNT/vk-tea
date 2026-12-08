package com.vktea.msg;

import android.graphics.Canvas;
import android.graphics.ColorFilter;
import android.graphics.Paint;
import android.graphics.PixelFormat;
import android.graphics.drawable.Drawable;

/** Three pulsing dots of the chat subtitle, drawn the Coffee way. */
public final class TypingDrawable extends Drawable {
    private static final int PHASES[] = {2, 1, 0};
    private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final float unit;
    private float count;

    public TypingDrawable(float density, int color) {
        // Coffee halves the dp values here: the dots span 24dp x 9dp.
        unit = density / 2f;
        paint.setColor(color);
    }

    @Override public int getIntrinsicWidth() { return (int) (48 * unit); }
    @Override public int getIntrinsicHeight() { return (int) (18 * unit); }

    @Override public void draw(Canvas canvas) {
        float middle = 9 * unit;
        for (int i = 0; i < PHASES.length; i++) {
            float percent = (float) (Math.sin(count + PHASES[i]) + 1) / 2f;
            paint.setAlpha((int) (255 * (0.4f + 0.6f * percent)));
            canvas.drawCircle((10 + 16 * i) * unit, middle, (4 + 2 * percent) * unit, paint);
        }
        count += 0.15f;
        invalidateSelf();
    }

    @Override public void setAlpha(int alpha) { paint.setAlpha(alpha); }
    @Override public void setColorFilter(ColorFilter filter) { paint.setColorFilter(filter); }
    @Override public int getOpacity() { return PixelFormat.TRANSLUCENT; }
}
