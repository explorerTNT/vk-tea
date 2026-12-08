package com.vktea.ui;

import android.app.Activity;
import android.app.Application;
import android.content.Context;
import android.os.Bundle;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.appcompat.app.AlertDialog;

import com.vktea.R;
import com.vktea.util.CrashReport;

import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.Locale;

/** Stores a sanitized crash section and offers to send it after the next launch. */
public final class CrashReporter {

    private static final String FILE_NAME = "crash_report.txt";
    private static final long MAX_AGE_MS = 7L * 24 * 60 * 60 * 1000L;
    private static final int MAX_BYTES = 16000;

    private static volatile String screen = "?";
    private static boolean prompted;
    private static boolean installed;
    private static Application application;
    private static Thread.UncaughtExceptionHandler previousHandler;

    private CrashReporter() {
    }

    private static void uncaught(Thread thread, Throwable error) {
        try {
            String time = new SimpleDateFormat("MM-dd HH:mm:ss", Locale.US).format(new Date());
            store(application, CrashReport.format(time, screen, CrashReport.threadName(thread.getName()), error));
        } catch (Throwable ignored) {
        }
        Thread.UncaughtExceptionHandler previous = previousHandler;
        if (previous != null) {
            previous.uncaughtException(thread, error);
        } else {
            error.printStackTrace(System.err);
        }
    }

    public static void install(Application app) {
        if (installed) {
            return;
        }
        installed = true;
        application = app;
        previousHandler = Thread.getDefaultUncaughtExceptionHandler();
        Thread.setDefaultUncaughtExceptionHandler(CrashReporter::uncaught);
        app.registerActivityLifecycleCallbacks(new Application.ActivityLifecycleCallbacks() {
            @Override public void onActivityResumed(@NonNull Activity activity) {
                screen = activity.getClass().getSimpleName();
                offer(activity);
            }

            @Override public void onActivityCreated(@NonNull Activity activity, @Nullable Bundle state) { }
            @Override public void onActivityStarted(@NonNull Activity activity) { }
            @Override public void onActivityPaused(@NonNull Activity activity) { }
            @Override public void onActivityStopped(@NonNull Activity activity) { }
            @Override public void onActivitySaveInstanceState(@NonNull Activity activity, @NonNull Bundle state) { }
            @Override public void onActivityDestroyed(@NonNull Activity activity) { }
        });
    }

    private static void offer(Activity activity) {
        if (prompted) {
            return;
        }
        String section = take(activity);
        if (section == null) {
            return;
        }
        prompted = true;
        if (activity.isFinishing() || activity.isDestroyed()) {
            return;
        }
        new AlertDialog.Builder(activity)
                .setTitle(R.string.crash_report_title)
                .setMessage(R.string.crash_report_message)
                .setNegativeButton(R.string.crash_report_later, null)
                .setPositiveButton(R.string.crash_report_send, (dialog, which) -> BugReporter.report(activity, section))
                .setCancelable(false)
                .show();
    }

    static void store(Context context, String section) {
        try {
            byte[] bytes = section.getBytes(StandardCharsets.UTF_8);
            try (FileOutputStream out = new FileOutputStream(file(context))) {
                out.write(bytes, 0, Math.min(bytes.length, MAX_BYTES));
            }
        } catch (IOException ignored) {
        }
    }

    /** Returns the stored section once, or null when there is none or it is older than a week. */
    static String take(Context context) {
        File file = file(context);
        if (!file.exists()) {
            return null;
        }
        String section = read(file);
        boolean stale = System.currentTimeMillis() - file.lastModified() > MAX_AGE_MS;
        file.delete();
        return stale || section.isEmpty() ? null : section;
    }

    private static String read(File file) {
        try (FileInputStream in = new FileInputStream(file)) {
            byte[] bytes = new byte[(int) Math.min(file.length(), MAX_BYTES)];
            int filled = 0;
            while (filled < bytes.length) {
                int read = in.read(bytes, filled, bytes.length - filled);
                if (read < 0) {
                    break;
                }
                filled += read;
            }
            return new String(bytes, 0, filled, StandardCharsets.UTF_8);
        } catch (IOException e) {
            return "";
        }
    }

    private static File file(Context context) {
        return new File(context.getNoBackupFilesDir(), FILE_NAME);
    }
}
