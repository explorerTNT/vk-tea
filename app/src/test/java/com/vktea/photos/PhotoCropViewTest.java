package com.vktea.photos;

import static org.junit.Assert.*;

import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.RectF;
import android.view.MotionEvent;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.annotation.Config;
import org.robolectric.annotation.GraphicsMode;

@RunWith(RobolectricTestRunner.class)
@Config(sdk = 28)
public class PhotoCropViewTest {
    @Test public void cropRotatesWithImageAndReturnsAfterFourTurns() {
        RectF original = new RectF(.10f, .20f, .70f, .90f);
        RectF once = PhotoCropView.rotateCrop(original);
        assertEquals(.10f, once.left, .0001f); assertEquals(.10f, once.top, .0001f);
        assertEquals(.80f, once.right, .0001f); assertEquals(.70f, once.bottom, .0001f);
        RectF result = once;
        for (int i = 0; i < 3; i++) result = PhotoCropView.rotateCrop(result);
        assertEquals(original.left, result.left, .0001f); assertEquals(original.top, result.top, .0001f);
        assertEquals(original.right, result.right, .0001f); assertEquals(original.bottom, result.bottom, .0001f);
    }

    @Test public void draggingCornerUpdatesNormalizedCropAndClampsToImage() {
        PhotoCropView view = new PhotoCropView(RuntimeEnvironment.getApplication());
        view.layout(0, 0, 400, 200);
        view.setImage(Bitmap.createBitmap(400, 200, Bitmap.Config.ARGB_8888));
        view.draw(new Canvas(Bitmap.createBitmap(400, 200, Bitmap.Config.ARGB_8888)));
        touch(view, MotionEvent.ACTION_DOWN, 0, 0);
        touch(view, MotionEvent.ACTION_MOVE, 100, 40);
        touch(view, MotionEvent.ACTION_UP, 100, 40);
        RectF value = view.crop();
        assertEquals(.25f, value.left, .001f); assertEquals(.20f, value.top, .001f);
        assertEquals(1f, value.right, .001f); assertEquals(1f, value.bottom, .001f);
        view.rotateClockwise(); value = view.crop();
        assertEquals(0f, value.left, .001f); assertEquals(.25f, value.top, .001f);
        assertEquals(.80f, value.right, .001f); assertEquals(1f, value.bottom, .001f);
    }

    @Test @GraphicsMode(GraphicsMode.Mode.NATIVE) public void previewRotationUsesCorrectOrientation() {
        PhotoCropView view = new PhotoCropView(RuntimeEnvironment.getApplication());
        Bitmap source = Bitmap.createBitmap(20, 10, Bitmap.Config.ARGB_8888);
        for (int y = 0; y < 10; y++) for (int x = 0; x < 20; x++) source.setPixel(x, y, x < 10 ? Color.RED : Color.BLUE);
        view.layout(0, 0, 200, 400); view.setImage(source); view.rotateClockwise();
        Bitmap rendered = Bitmap.createBitmap(200, 400, Bitmap.Config.ARGB_8888);
        view.draw(new Canvas(rendered));
        assertEquals(Color.RED, rendered.getPixel(100, 100));
        assertEquals(Color.BLUE, rendered.getPixel(100, 300));
    }
    private static void touch(PhotoCropView view, int action, float x, float y) {
        MotionEvent event = MotionEvent.obtain(0, 0, action, x, y, 0);
        try { assertTrue(view.onTouchEvent(event)); } finally { event.recycle(); }
    }
}
