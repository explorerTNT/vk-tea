package com.vktea.share;

import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import android.content.ComponentName;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.content.pm.ResolveInfo;

import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.annotation.Config;

import java.util.List;

@RunWith(RobolectricTestRunner.class)
@Config(sdk = 28)
public class ExternalShareManifestTest {
    @Test public void androidCanRouteSupportedSharesButNotArbitraryFiles() throws Exception {
        PackageManager pm = RuntimeEnvironment.getApplication().getPackageManager();
        ComponentName component = new ComponentName(RuntimeEnvironment.getApplication(), ExternalShareActivity.class);
        assertTrue(pm.getActivityInfo(component, 0).exported);
        assertTrue(matches(pm, Intent.ACTION_SEND, "text/plain", component));
        assertTrue(matches(pm, Intent.ACTION_SEND, "image/jpeg", component));
        assertTrue(matches(pm, Intent.ACTION_SEND_MULTIPLE, "image/png", component));
        assertFalse(matches(pm, Intent.ACTION_SEND, "application/pdf", component));
        assertFalse(matches(pm, Intent.ACTION_SEND_MULTIPLE, "text/plain", component));
    }

    private static boolean matches(PackageManager pm, String action, String mime, ComponentName expected) {
        Intent intent = new Intent(action).setType(mime);
        List<ResolveInfo> activities = pm.queryIntentActivities(intent, PackageManager.MATCH_DEFAULT_ONLY);
        for (ResolveInfo info : activities) {
            if (expected.getPackageName().equals(info.activityInfo.packageName)
                    && expected.getClassName().equals(info.activityInfo.name)) return true;
        }
        return false;
    }
}
