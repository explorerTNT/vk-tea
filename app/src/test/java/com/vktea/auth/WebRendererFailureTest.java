package com.vktea.auth;

import static org.junit.Assert.*;

import android.content.Intent;
import android.net.Uri;
import android.webkit.WebView;
import com.vktea.R;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.Robolectric;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.android.controller.ActivityController;
import org.robolectric.annotation.Config;

@RunWith(RobolectricTestRunner.class)
@Config(sdk = 28)
public class WebRendererFailureTest {
    @Test public void failedRendererRemovesWebViewAndClosesScreen() {
        Intent intent = new Intent(Intent.ACTION_VIEW, Uri.parse("about:blank"));
        try (ActivityController<AuthWebViewActivity> controller =
                     Robolectric.buildActivity(AuthWebViewActivity.class, intent).setup()) {
            AuthWebViewActivity activity = controller.get();
            WebView view = activity.findViewById(R.id.auth_web);
            assertTrue(view.getWebViewClient().onRenderProcessGone(view, null));
            assertNull(view.getParent());
            assertTrue(activity.isFinishing());
        }
    }
}
