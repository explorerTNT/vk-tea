package com.vktea.util;

import java.util.regex.Pattern;

/**
 * Builds the crash section of a report. It consists of class names, source frames and the
 * screen name; exception messages are kept only when the VM generated them, so app code can
 * never leak account data through a message.
 */
public final class CrashReport {

    private static final int MAX_CAUSES = 5;
    private static final int MAX_FRAMES = 40;
    private static final int MAX_CAUSE_FRAMES = 15;
    private static final Pattern SAFE_NAME = Pattern.compile("[A-Za-z0-9_.$]{1,60}");
    private static final Pattern SAFE_THREAD = Pattern.compile("[A-Za-z0-9 _.-]{1,40}");
    private static final Pattern IDS = Pattern.compile("\\d{4,}");
    private static final Pattern CONTROL = Pattern.compile("[\\x00-\\x1F]");
    private static final Pattern VM_MESSAGE = Pattern.compile(
            "(?:Attempt to|Cannot) (?:invoke|read|write|assign|cast|store|load|return|create|throw|get|put)[\\x20-\\x7E]{0,160}"
                    + "|Index -?\\d+ out of bounds for length \\d+"
                    + "|/ by zero"
                    + "|class [\\w.$]+ cannot be cast to class [\\w.$]+[\\x20-\\x7E]{0,80}");

    private CrashReport() {
    }

    public static String format(String time, String screen, String threadName, Throwable error) {
        StringBuilder sb = new StringBuilder("## Сбой\n```\n");
        sb.append("время:  ").append(cut(time, 32)).append('\n');
        sb.append("экран:  ").append(safeName(screen)).append('\n');
        sb.append("поток:  ").append(threadName(threadName)).append('\n');
        append(sb, error, 0);
        return sb.append("```\n").toString();
    }

    public static String threadName(String name) {
        return name != null && SAFE_THREAD.matcher(name).matches() ? name : "worker";
    }

    static String safeName(String value) {
        return value != null && SAFE_NAME.matcher(value).matches() ? value : "?";
    }

    static String describe(Throwable error) {
        String name = error.getClass().getName();
        String message = message(error.getMessage());
        return message == null ? name : name + ": " + message;
    }

    static String message(String message) {
        return message != null && VM_MESSAGE.matcher(message).matches() ? IDS.matcher(message).replaceAll("#") : null;
    }

    private static void append(StringBuilder sb, Throwable error, int depth) {
        StringBuilder pad = new StringBuilder();
        for (int i = 0; i < depth; i++) {
            pad.append("  ");
        }
        String indent = pad.toString();
        sb.append(indent).append(depth == 0 ? "исключение: " : "причина: ");
        if (error == null) {
            sb.append("неизвестно\n");
            return;
        }
        sb.append(describe(error)).append('\n');
        int limit = depth == 0 ? MAX_FRAMES : MAX_CAUSE_FRAMES;
        StackTraceElement[] frames = error.getStackTrace();
        for (int i = 0; i < frames.length && i < limit; i++) {
            sb.append(indent).append("  at ").append(frames[i].getClassName()).append('.')
                    .append(frames[i].getMethodName()).append('(').append(frame(frames[i])).append(")\n");
        }
        Throwable cause = error.getCause();
        if (cause != null && cause != error && depth + 1 < MAX_CAUSES) {
            append(sb, cause, depth + 1);
        }
    }

    private static String frame(StackTraceElement element) {
        String file = element.getFileName();
        return file == null ? "Unknown Source" : file + ":" + element.getLineNumber();
    }

    private static String cut(String value, int limit) {
        if (value == null) {
            return "?";
        }
        String line = CONTROL.matcher(value).replaceAll(" ");
        return line.length() > limit ? line.substring(0, limit) : line;
    }
}
