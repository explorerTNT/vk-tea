package com.vktea.msg.info;

import android.content.Context;
import android.util.AttributeSet;

/** Квадратная ячейка сетки: высота всегда равна ширине, независимо от колонок. */
public final class SquareImageView extends androidx.appcompat.widget.AppCompatImageView {
    public SquareImageView(Context context, AttributeSet attrs) { super(context, attrs); }

    @Override protected void onMeasure(int widthMeasureSpec, int heightMeasureSpec) {
        super.onMeasure(widthMeasureSpec, widthMeasureSpec);
        setMeasuredDimension(getMeasuredWidth(), getMeasuredWidth());
    }
}
