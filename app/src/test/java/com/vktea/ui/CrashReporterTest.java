package com.vktea.ui;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import android.content.Context;

import com.vktea.auth.AuthLog;
import com.vktea.util.AppLog;

import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.annotation.Config;

import java.io.File;

@RunWith(RobolectricTestRunner.class)
@Config(sdk = 28)
public class CrashReporterTest {

    private static final String SECTION = "## Сбой\n```\nисключение: java.lang.NullPointerException\n```\n";

    @Test public void storedSectionIsHandedOverOnce() {
        Context context = RuntimeEnvironment.getApplication();
        assertNull(CrashReporter.take(context));
        CrashReporter.store(context, SECTION);
        assertEquals(SECTION, CrashReporter.take(context));
        assertNull(CrashReporter.take(context));
    }

    @Test public void staleSectionIsDropped() {
        Context context = RuntimeEnvironment.getApplication();
        CrashReporter.store(context, "old");
        File file = new File(context.getNoBackupFilesDir(), "crash_report.txt");
        assertTrue(file.setLastModified(System.currentTimeMillis() - 8L * 24 * 60 * 60 * 1000L));
        assertNull(CrashReporter.take(context));
        assertFalse(file.exists());
    }

    @Test public void manualReportCarriesNoAccountData() {
        Context context = RuntimeEnvironment.getApplication();
        AuthLog.log("branch", "SUCCESS user=987654321 secret=no");
        AppLog.log("api", "messages.getHistory: api error");
        String report = BugReporter.buildReport(context, null);
        assertFalse(report, report.contains("987654321"));
        assertFalse(report, report.contains("| Сессия |"));
        assertTrue(report, report.contains("user=*** secret=***"));
        assertTrue(report, report.contains("messages.getHistory: api error"));
    }

    @Test public void crashReportEmbedsTheSanitizedSection() {
        Context context = RuntimeEnvironment.getApplication();
        String report = BugReporter.buildReport(context, SECTION);
        assertTrue(report, report.contains("Отчёт о сбое в приложении"));
        assertTrue(report, report.contains("исключение: java.lang.NullPointerException"));
        assertFalse(BugReporter.buildReport(context, null).contains("## Сбой"));
    }
}
