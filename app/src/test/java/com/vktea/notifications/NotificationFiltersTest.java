package com.vktea.notifications;

import static org.junit.Assert.*;

import android.app.Application;
import com.vktea.auth.Session;
import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.annotation.Config;

@RunWith(RobolectricTestRunner.class)
@Config(sdk = 28)
public class NotificationFiltersTest {
    private Application context;
    @Before public void setup() {
        context = RuntimeEnvironment.getApplication();
        context.getSharedPreferences("notification_filters", 0).edit().clear().commit();
        context.getSharedPreferences("session", 0).edit().clear().commit();
    }
    @After public void cleanup() {
        context.getSharedPreferences("notification_filters", 0).edit().clear().commit();
        context.getSharedPreferences("session", 0).edit().clear().commit();
    }
    @Test public void preferencesAreIsolatedPerAccountAndCanonicalized() {
        context.getSharedPreferences("session", 0).edit().putString("access_token", "synthetic").putString("user_id", "41").commit();
        NotificationFilters.write(context, "likes,wall");
        assertEquals("wall,likes", NotificationFilters.read(context));
        context.getSharedPreferences("session", 0).edit().putString("user_id", "42").commit();
        assertEquals("", NotificationFilters.read(context));
        NotificationFilters.write(context, "comments");
        context.getSharedPreferences("session", 0).edit().putString("user_id", "41").commit();
        assertEquals("wall,likes", NotificationFilters.read(context));
    }
    @Test public void unknownAndDuplicateValuesAreRejected() {
        try { NotificationFilters.canonical("likes,unknown"); fail(); } catch (IllegalArgumentException expected) { }
        try { NotificationFilters.canonical("likes,likes"); fail(); } catch (IllegalArgumentException expected) { }
    }
}
