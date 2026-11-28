package com.vktea.audio;

import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import android.content.Context;
import android.content.ContextWrapper;
import androidx.media3.common.MediaItem;
import androidx.media3.common.util.UnstableApi;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.annotation.Config;
import java.util.concurrent.atomic.AtomicBoolean;

@RunWith(RobolectricTestRunner.class)
@Config(sdk = 28)
@androidx.annotation.OptIn(markerClass = UnstableApi.class)
public class AudioOfflineContextTest {
    @Test public void wrappedContextUsesApplicationWithoutStartingNetworkForInvalidTrack() {
        Context wrapped = new ContextWrapper(RuntimeEnvironment.getApplication());
        AtomicBoolean called = new AtomicBoolean();
        AudioOfflineCache.download(wrapped, new MediaItem.Builder().setMediaId("synthetic-local").build(),
                (success, error) -> { called.set(true); assertFalse(success); });
        assertTrue(called.get());
    }
}
