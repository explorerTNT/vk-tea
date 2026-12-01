package com.vktea.pin;

import com.vktea.VKTeaApplication;

/** Ordinary offline tests model a fresh install without a PIN or Android Keystore.
 * PIN tests explicitly install their own state reader and verify the protected paths. */
public final class UnprotectedTestApplication extends VKTeaApplication {
    @Override public void onCreate() {
        super.onCreate();
        PinGuard.setStateReaderForTests(context -> PinStore.State.DISABLED);
    }
}
