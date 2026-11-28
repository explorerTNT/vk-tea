package com.vktea.audio;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;

/** Accepts only immutable widget PendingIntents; never starts an absent playback service. */
@androidx.annotation.OptIn(markerClass = androidx.media3.common.util.UnstableApi.class)
public final class AudioWidgetActionReceiver extends BroadcastReceiver {
    @Override public void onReceive(Context context, Intent intent) {
        if (intent == null || !AudioWidgetProvider.ACTION_TOGGLE.equals(intent.getAction())) return;
        long generation = intent.getLongExtra(AudioWidgetProvider.EXTRA_GENERATION, -1);
        String mediaId = intent.getStringExtra(AudioWidgetProvider.EXTRA_MEDIA_ID);
        if (mediaId == null || !AudioWidgetProvider.matches(context, generation, mediaId)) {
            AudioWidgetProvider.refresh(context);
            return;
        }
        context.sendBroadcast(new Intent(AudioPlaybackService.ACTION_WIDGET_TOGGLE)
                .setPackage(context.getPackageName())
                .putExtra(AudioWidgetProvider.EXTRA_GENERATION, generation)
                .putExtra(AudioWidgetProvider.EXTRA_MEDIA_ID, mediaId));
    }
}
