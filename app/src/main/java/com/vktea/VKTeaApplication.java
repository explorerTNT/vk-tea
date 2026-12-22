package com.vktea;

import android.app.Application;

public class VKTeaApplication extends Application {
    @androidx.annotation.OptIn(markerClass = androidx.media3.common.util.UnstableApi.class)
    @Override public void onCreate() {
        super.onCreate();
        com.vktea.ui.AppearanceSettings.apply(this);
        com.vktea.pin.PinGuard.install(this);
        com.vktea.feed.FeedDiskCache.scheduleLegacyCleanup(this);
        com.vktea.audio.AudioOfflineCache.resumeRetired(this);
        com.vktea.ui.CrashReporter.install(this);
    }
}
