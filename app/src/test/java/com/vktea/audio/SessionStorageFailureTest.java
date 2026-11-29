package com.vktea.audio;

import static org.junit.Assert.*;

import android.content.Context;
import android.content.ContextWrapper;
import android.content.SharedPreferences;
import com.vktea.auth.Session;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.annotation.Config;
import org.robolectric.util.ReflectionHelpers;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Proxy;

@RunWith(RobolectricTestRunner.class)
@Config(sdk = 28)
public class SessionStorageFailureTest {
    @Test public void failedPersistenceInvalidatesSessionInCurrentProcess() {
        Context base = RuntimeEnvironment.getApplication();
        base.getSharedPreferences("session", Context.MODE_PRIVATE).edit().clear().commit();
        Session.save(base, "synthetic-old-token", "synthetic-old-id");
        long old = Session.generation();
        Context failing = new ContextWrapper(base) {
            @Override public SharedPreferences getSharedPreferences(String name, int mode) {
                SharedPreferences real = super.getSharedPreferences(name, mode);
                if (!"session".equals(name)) return real;
                return (SharedPreferences) Proxy.newProxyInstance(SharedPreferences.class.getClassLoader(),
                        new Class[]{SharedPreferences.class}, (proxy, method, args) -> {
                            try {
                                Object value = method.invoke(real, args);
                                if (!method.getName().equals("edit")) return value;
                                SharedPreferences.Editor editor = (SharedPreferences.Editor) value;
                                return Proxy.newProxyInstance(SharedPreferences.Editor.class.getClassLoader(),
                                        new Class[]{SharedPreferences.Editor.class}, (p, m, a) -> {
                                            try {
                                                Object result = m.invoke(editor, a);
                                                if (m.getName().equals("commit")) return false;
                                                return result == editor ? p : result;
                                            } catch (InvocationTargetException e) { throw e.getCause(); }
                                        });
                            } catch (InvocationTargetException e) { throw e.getCause(); }
                        });
            }
        };
        try {
            try { Session.save(failing, "synthetic-new-token", "synthetic-new-id"); fail("Expected storage error"); }
            catch (IllegalStateException expected) { /* persisted state is unknown */ }
            assertNotEquals(old, Session.generation());
            assertFalse(Session.isAuthorized(base));
            assertNull(Session.getToken(base));
            assertNull(Session.snapshot(base).userId);
            assertTrue(Session.storageUnavailable());
            assertTrue(Session.audioCleanupPending(base, Session.audioAccountHash("synthetic-old-id")));
        } finally {
            ReflectionHelpers.setStaticField(Session.class, "persistenceFault", false);
            base.getSharedPreferences("session", Context.MODE_PRIVATE).edit().clear().commit();
        }
    }
}
