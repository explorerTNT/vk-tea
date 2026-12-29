package com.vktea.stories;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.RectF;
import android.util.AttributeSet;
import android.view.View;

import androidx.annotation.Nullable;

/** Отрезки прогресса над историей: по одному на историю владельца, текущий заполняется. */
public final class StoryProgressView extends View {
    private final Paint track = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint done = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final RectF rect = new RectF();
    private final float barHeight;
    private final float gap;
    private final float radius;
    private int count = 1;
    private int index;
    private float fraction;

    public StoryProgressView(Context context, @Nullable AttributeSet attributes) {
        super(context, attributes);
        float density = context.getResources().getDisplayMetrics().density;
        barHeight = 2.5f * density;
        gap = 6 * density;
        radius = barHeight / 2;
        track.setColor(0x66FFFFFF);
        done.setColor(0xFFFFFFFF);
    }

    /** Новая история того же владельца: отрезки те же, заполнен только пройденный путь. */
    public void setSegments(int count, int index) {
        this.count = Math.max(1, count);
        this.index = Math.max(0, Math.min(this.count - 1, index));
        fraction = 0;
        invalidate();
    }

    public void setProgress(int index, float fraction) {
        this.index = index;
        this.fraction = Math.max(0f, Math.min(1f, fraction));
        invalidate();
    }

    @Override protected void onMeasure(int widthMeasureSpec, int heightMeasureSpec) {
        int height = MeasureSpec.getSize(heightMeasureSpec);
        if (MeasureSpec.getMode(heightMeasureSpec) == MeasureSpec.UNSPECIFIED || height < barHeight) {
            height = Math.round(barHeight);
        }
        setMeasuredDimension(MeasureSpec.getSize(widthMeasureSpec), height);
    }

    @Override protected void onDraw(Canvas canvas) {
        int width = getWidth() - getPaddingLeft() - getPaddingRight();
        if (width <= 0) return;
        float segment = (width - gap * (count - 1)) / count;
        float top = getPaddingTop() + (getHeight() - getPaddingTop() - getPaddingBottom() - barHeight) / 2f;
        for (int position = 0; position < count; position++) {
            float left = getPaddingLeft() + position * (segment + gap);
            rect.set(left, top, left + segment, top + barHeight);
            canvas.drawRoundRect(rect, radius, radius, track);
            float part = position < index ? 1f : position == index ? fraction : 0f;
            if (part > 0f) {
                rect.right = left + segment * part;
                canvas.drawRoundRect(rect, radius, radius, done);
            }
        }
    }
}
