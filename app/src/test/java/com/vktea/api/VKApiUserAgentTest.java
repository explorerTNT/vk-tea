package com.vktea.api;

import static org.junit.Assert.assertTrue;
import java.util.Locale;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;

@RunWith(RobolectricTestRunner.class)
@Config(sdk = 28)
public class VKApiUserAgentTest {
    @Test public void userAgentUsesCurrentLocaleAfterItChanges() {
        Locale previous = Locale.getDefault();
        try {
            Locale.setDefault(Locale.forLanguageTag("en-US"));
            assertTrue(VKApi.userAgent().endsWith("; en)"));
            Locale.setDefault(Locale.forLanguageTag("ru-RU"));
            assertTrue(VKApi.userAgent().endsWith("; ru)"));
        } finally {
            Locale.setDefault(previous);
        }
    }
}
