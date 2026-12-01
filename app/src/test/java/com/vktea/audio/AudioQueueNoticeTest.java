package com.vktea.audio;

import static org.junit.Assert.*;

import android.content.Context;
import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.annotation.Config;

@RunWith(RobolectricTestRunner.class)
@Config(sdk = 28)
public class AudioQueueNoticeTest {
    private Context context;
    @Before public void setup() {
        context = RuntimeEnvironment.getApplication();
        context.getSharedPreferences("audio_queue_notice", Context.MODE_PRIVATE).edit().clear().commit();
    }
    @After public void cleanup() {
        context.getSharedPreferences("audio_queue_notice", Context.MODE_PRIVATE).edit().clear().commit();
    }

    @Test public void noticesAggregateAndAreConsumedOnlyOnce() {
        AudioQueueNotice.record(context, "41", 2, 0, false, false);
        AudioQueueNotice.record(context, "41", 2, 3, true, false);
        AudioQueueNotice.record(context, "41", 1, 0, false, true);
        AudioQueueNotice.Notice notice = AudioQueueNotice.consume(context, "41");
        assertNotNull(notice);
        assertEquals(2, notice.excluded);
        assertEquals(3, notice.unavailable);
        assertTrue(notice.localFileError);
        assertTrue(notice.failed);
        assertNull(AudioQueueNotice.consume(context, "41"));
    }

    @Test public void anotherAccountCannotReadPreviousNotice() {
        AudioQueueNotice.record(context, "41", 2, 1, true, true);
        assertNull(AudioQueueNotice.consume(context, "42"));
        assertNull(AudioQueueNotice.consume(context, "41"));
        AudioQueueNotice.record(context, "41", 2, 1, true, true);
        AudioQueueNotice.record(context, "42", 1, 0, false, false);
        AudioQueueNotice.Notice notice = AudioQueueNotice.consume(context, "42");
        assertNotNull(notice);
        assertEquals(1, notice.excluded);
        assertEquals(0, notice.unavailable);
        assertFalse(notice.localFileError);
        assertFalse(notice.failed);
    }
}
