package com.vktea.util;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

public class CrashReportTest {

    private static final class Own extends Exception {
        Own(String message) {
            super(message);
        }
    }

    @Test public void reportNamesScreenThreadAndFramesOnly() {
        RuntimeException error = new IllegalStateException("For input string: \"Иван Петров 123456\"");
        error.setStackTrace(new StackTraceElement[]{
                new StackTraceElement("com.vktea.msg.ChatActivity", "render", "ChatActivity.java", 1488)});
        String report = CrashReport.format("12-08 15:20:03", "ChatActivity", "main", error);
        assertTrue(report, report.contains("экран:  ChatActivity"));
        assertTrue(report, report.contains("поток:  main"));
        assertTrue(report, report.contains("исключение: java.lang.IllegalStateException\n"));
        assertTrue(report, report.contains("  at com.vktea.msg.ChatActivity.render(ChatActivity.java:1488)\n"));
        assertFalse(report, report.contains("Иван"));
        assertFalse(report, report.contains("123456"));
    }

    @Test public void onlyVmGeneratedMessagesSurviveWithoutIds() {
        assertEquals("com.vktea.util.CrashReportTest$Own", CrashReport.describe(new Own("publish: payload 123456")));
        assertTrue(CrashReport.describe(new NullPointerException("Attempt to invoke virtual method 'int java.lang.String.length()' on a null object reference"))
                .endsWith("on a null object reference"));
        assertEquals("java.lang.NullPointerException", CrashReport.describe(new NullPointerException("user Иван 123456")));
        assertEquals("java.lang.NullPointerException", CrashReport.describe(new NullPointerException("Attempt to open peer 2000000123")));
        assertEquals("java.lang.IndexOutOfBoundsException: Index # out of bounds for length 3",
                CrashReport.describe(new IndexOutOfBoundsException("Index 12345 out of bounds for length 3")));
        assertEquals("java.lang.NumberFormatException", CrashReport.describe(new NumberFormatException("For input string: \"Иван\"")));
    }

    @Test public void causesAreChainedAndFramesCapped() {
        StackTraceElement[] frames = new StackTraceElement[100];
        for (int i = 0; i < frames.length; i++) {
            frames[i] = new StackTraceElement("com.vktea.Main", "run", "Main.java", i);
        }
        RuntimeException top = new RuntimeException(new UnsupportedOperationException("x"));
        top.setStackTrace(frames);
        String report = CrashReport.format("12-08 15:20:03", "MainActivity", "OkHttp https://api.vk.com/method/x", top);
        assertTrue(report, report.contains("поток:  worker"));
        assertTrue(report, report.contains("  причина: java.lang.UnsupportedOperationException\n"));
        assertEquals(40, report.split("  at com.vktea.Main", -1).length - 1);
        assertTrue(report, report.startsWith("## Сбой\n```\n") && report.endsWith("```\n"));
    }
}
