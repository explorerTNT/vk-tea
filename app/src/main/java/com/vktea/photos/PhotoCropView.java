package com.vktea.photos;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Matrix;
import android.graphics.Paint;
import android.graphics.RectF;
import android.view.MotionEvent;
import android.view.View;
import com.vktea.R;

/** Image and draggable crop rectangle. Rectangle coordinates are relative to the rotated image. */
final class PhotoCropView extends View {
    private final Paint imagePaint = new Paint(Paint.ANTI_ALIAS_FLAG | Paint.FILTER_BITMAP_FLAG);
    private final Paint shadePaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint linePaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final RectF crop = new RectF(0, 0, 1, 1);
    private final RectF displayed = new RectF();
    private Bitmap bitmap;
    private int rotation;
    private int handle;
    private float lastX, lastY;

    PhotoCropView(Context context) {
        super(context);
        setLayerType(View.LAYER_TYPE_SOFTWARE, null);
        setSaveEnabled(false);
        setFocusable(true);
        setContentDescription(context.getString(R.string.photo_crop_description));
        shadePaint.setColor(0x99000000);
        linePaint.setColor(Color.WHITE);
        linePaint.setStyle(Paint.Style.STROKE);
        linePaint.setStrokeWidth(dp(2));
    }
    void setImage(Bitmap value) { bitmap = value; invalidate(); }
    RectF crop() { return new RectF(crop); }
    int rotation() { return rotation; }
    void setState(int degrees, RectF rectangle) {
        rotation = ((degrees % 360) + 360) % 360;
        if (rotation % 90 != 0) rotation = 0;
        if (rectangle == null || rectangle.left < 0 || rectangle.top < 0 || rectangle.right > 1 || rectangle.bottom > 1
                || rectangle.width() <= 0 || rectangle.height() <= 0) crop.set(0, 0, 1, 1);
        else crop.set(rectangle);
        invalidate();
    }
    void rotateClockwise() { RectF next = rotateCrop(crop); crop.set(next); rotation = (rotation + 90) % 360; invalidate(); }
    static RectF rotateCrop(RectF old) { return new RectF(1f - old.bottom, old.left, 1f - old.top, old.right); }

    @Override protected void onDraw(Canvas canvas) {
        super.onDraw(canvas);
        canvas.drawColor(Color.BLACK);
        if (bitmap == null || bitmap.isRecycled() || getWidth() <= 0 || getHeight() <= 0) return;
        int width = bitmap.getWidth(), height = bitmap.getHeight();
        int rw = rotation % 180 == 0 ? width : height, rh = rotation % 180 == 0 ? height : width;
        float scale = Math.min((float) getWidth() / rw, (float) getHeight() / rh);
        float x = (getWidth() - rw * scale) / 2f, y = (getHeight() - rh * scale) / 2f;
        displayed.set(x, y, x + rw * scale, y + rh * scale);
        Matrix matrix = new Matrix();
        matrix.setRotate(rotation);
        if (rotation == 90) matrix.postTranslate(height, 0);
        else if (rotation == 180) matrix.postTranslate(width, height);
        else if (rotation == 270) matrix.postTranslate(0, width);
        matrix.postScale(scale, scale); matrix.postTranslate(x, y);
        canvas.drawBitmap(bitmap, matrix, imagePaint);

        float l = x + crop.left * displayed.width(), t = y + crop.top * displayed.height();
        float r = x + crop.right * displayed.width(), b = y + crop.bottom * displayed.height();
        canvas.drawRect(displayed.left, displayed.top, displayed.right, t, shadePaint);
        canvas.drawRect(displayed.left, b, displayed.right, displayed.bottom, shadePaint);
        canvas.drawRect(displayed.left, t, l, b, shadePaint);
        canvas.drawRect(r, t, displayed.right, b, shadePaint);
        canvas.drawRect(l, t, r, b, linePaint);
        float arm = dp(16);
        linePaint.setStrokeWidth(dp(4));
        canvas.drawLine(l, t, l + arm, t, linePaint); canvas.drawLine(l, t, l, t + arm, linePaint);
        canvas.drawLine(r, t, r - arm, t, linePaint); canvas.drawLine(r, t, r, t + arm, linePaint);
        canvas.drawLine(l, b, l + arm, b, linePaint); canvas.drawLine(l, b, l, b - arm, linePaint);
        canvas.drawLine(r, b, r - arm, b, linePaint); canvas.drawLine(r, b, r, b - arm, linePaint);
        linePaint.setStrokeWidth(dp(2));
    }

    @Override public boolean onTouchEvent(MotionEvent event) {
        if (!isEnabled() || bitmap == null || displayed.width() <= 0 || displayed.height() <= 0) return false;
        float x = event.getX(), y = event.getY();
        switch (event.getActionMasked()) {
            case MotionEvent.ACTION_DOWN:
                float l = displayed.left + crop.left * displayed.width(), r = displayed.left + crop.right * displayed.width();
                float t = displayed.top + crop.top * displayed.height(), b = displayed.top + crop.bottom * displayed.height();
                float slop = dp(32);
                if (y >= t - slop && y <= b + slop) {
                    if (Math.abs(x - l) <= slop) handle |= 1;
                    else if (Math.abs(x - r) <= slop) handle |= 2;
                }
                if (x >= l - slop && x <= r + slop) {
                    if (Math.abs(y - t) <= slop) handle |= 4;
                    else if (Math.abs(y - b) <= slop) handle |= 8;
                }
                if (handle == 0 && x >= l && x <= r && y >= t && y <= b) handle = 16;
                if (handle == 0) return false;
                lastX = x; lastY = y;
                if (getParent() != null) getParent().requestDisallowInterceptTouchEvent(true);
                return true;
            case MotionEvent.ACTION_MOVE:
                if (handle == 0) return false;
                float dx = (x - lastX) / displayed.width(), dy = (y - lastY) / displayed.height();
                float minX = Math.min(.25f, dp(36) / displayed.width()), minY = Math.min(.25f, dp(36) / displayed.height());
                if ((handle & 16) != 0) {
                    dx = Math.max(-crop.left, Math.min(1 - crop.right, dx));
                    dy = Math.max(-crop.top, Math.min(1 - crop.bottom, dy));
                    crop.offset(dx, dy);
                } else {
                    if ((handle & 1) != 0) crop.left = Math.max(0, Math.min(crop.right - minX, crop.left + dx));
                    if ((handle & 2) != 0) crop.right = Math.min(1, Math.max(crop.left + minX, crop.right + dx));
                    if ((handle & 4) != 0) crop.top = Math.max(0, Math.min(crop.bottom - minY, crop.top + dy));
                    if ((handle & 8) != 0) crop.bottom = Math.min(1, Math.max(crop.top + minY, crop.bottom + dy));
                }
                lastX = x; lastY = y; invalidate(); return true;
            case MotionEvent.ACTION_UP:
                handle = 0; performClick(); return true;
            case MotionEvent.ACTION_CANCEL:
                handle = 0; return true;
            default: return true;
        }
    }
    @Override public boolean performClick() { super.performClick(); return true; }
    private float dp(float value) { return value * getResources().getDisplayMetrics().density; }
}
