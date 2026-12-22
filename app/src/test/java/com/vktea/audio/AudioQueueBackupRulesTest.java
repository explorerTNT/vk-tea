package com.vktea.audio;

import static org.junit.Assert.*;

import android.content.Context;
import android.content.res.XmlResourceParser;
import com.vktea.R;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.annotation.Config;
import org.xmlpull.v1.XmlPullParser;
import java.util.HashSet;
import java.util.Set;

@RunWith(RobolectricTestRunner.class)
@Config(sdk = 28)
public class AudioQueueBackupRulesTest {
    @Test public void bothQueueFilesExcludedFromBackupAndDeviceTransfer() throws Exception {
        Context context = RuntimeEnvironment.getApplication();
        assertEquals(set("audio_queue.xml", "audio_queue_notice.xml", "message_notification_state.xml"), excludes(context, R.xml.audio_queue_backup_rules, "full-backup-content"));
        assertEquals(set("audio_queue.xml", "audio_queue_notice.xml", "message_notification_state.xml"), excludes(context, R.xml.audio_queue_extraction_rules, "cloud-backup"));
        assertEquals(set("audio_queue.xml", "audio_queue_notice.xml", "message_notification_state.xml"), excludes(context, R.xml.audio_queue_extraction_rules, "device-transfer"));
    }

    private static Set<String> excludes(Context context, int resource, String section) throws Exception {
        Set<String> paths = new HashSet<>();
        try (XmlResourceParser parser = context.getResources().getXml(resource)) {
            boolean inSection = false;
            while (parser.next() != XmlPullParser.END_DOCUMENT) {
                if (parser.getEventType() == XmlPullParser.START_TAG) {
                    if (section.equals(parser.getName())) inSection = true;
                    if (inSection && "include".equals(parser.getName())) fail("Other backups must retain their defaults");
                    if (inSection && "exclude".equals(parser.getName())
                            && "sharedpref".equals(parser.getAttributeValue(null, "domain"))) {
                        paths.add(parser.getAttributeValue(null, "path"));
                    }
                } else if (parser.getEventType() == XmlPullParser.END_TAG && section.equals(parser.getName())) {
                    inSection = false;
                }
            }
        }
        return paths;
    }

    private static Set<String> set(String... values) {
        return new HashSet<>(java.util.Arrays.asList(values));
    }
}
