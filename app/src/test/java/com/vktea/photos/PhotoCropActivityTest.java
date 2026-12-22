package com.vktea.photos;

import static org.junit.Assert.*;
import static org.robolectric.Shadows.shadowOf;

import android.content.Intent;
import android.net.Uri;
import android.view.View;
import android.view.ViewGroup;
import android.widget.Button;
import com.vktea.R;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.Robolectric;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.android.controller.ActivityController;
import org.robolectric.annotation.Config;

@RunWith(RobolectricTestRunner.class)
@Config(sdk = 28)
public class PhotoCropActivityTest {
    @Test public void originalButtonReturnsOnlySelectedUriWithoutSubmitting() {
        Uri original = Uri.parse("content://synthetic.example/animation.gif");
        Intent intent = new Intent(RuntimeEnvironment.getApplication(), PhotoCropActivity.class).setData(original);
        ActivityController<PhotoCropActivity> controller = Robolectric.buildActivity(PhotoCropActivity.class, intent).setup();
        PhotoCropActivity activity = controller.get();
        Button originalButton = findButton(activity.findViewById(android.R.id.content), activity.getString(R.string.photo_crop_original));
        assertNotNull(originalButton); assertTrue(originalButton.performClick());
        Intent result = shadowOf(activity).getResultIntent();
        assertEquals(android.app.Activity.RESULT_OK, shadowOf(activity).getResultCode());
        assertNotNull(result); assertEquals(original, result.getData());
        assertTrue(result.getBooleanExtra("original", false));
        controller.pause().stop().destroy();
    }
    private static Button findButton(View view, String text) {
        if (view instanceof Button && text.contentEquals(((Button) view).getText())) return (Button) view;
        if (view instanceof ViewGroup) {
            ViewGroup group = (ViewGroup) view;
            for (int i = 0; i < group.getChildCount(); i++) {
                Button found = findButton(group.getChildAt(i), text);
                if (found != null) return found;
            }
        }
        return null;
    }
}
