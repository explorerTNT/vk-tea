package com.vktea.msg;

import android.content.Context;

/** Local, opt-in read-receipt preference shared by chats on this device. */
public final class ChatPrivacyPreferences {
    private static final String PREFS = "settings";
    private static final String HIDE_READ = "hide_message_read_receipts";

    private ChatPrivacyPreferences() { }

    public static boolean hideReadReceipts(Context context) {
        return context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getBoolean(HIDE_READ, false);
    }

    public static void setHideReadReceipts(Context context, boolean hide) {
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putBoolean(HIDE_READ, hide).apply();
    }
}
