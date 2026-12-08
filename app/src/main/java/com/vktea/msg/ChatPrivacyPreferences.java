package com.vktea.msg;

import android.content.Context;
import android.content.SharedPreferences;

/** Local read-receipt and typing preferences shared by chats on this device. */
public final class ChatPrivacyPreferences {
    private static final String PREFS = "settings";
    private static final String HIDE_READ = "hide_message_read_receipts";
    private static final String CHAT_PREFS = "chat_read_receipt_overrides";
    private static final String HIDE_TYPING = "hide_typing";
    private static final String TYPING_PREFS = "chat_typing_overrides";

    public enum ReadMode { INHERIT, HIDE, SEND }

    private ChatPrivacyPreferences() { }

    public static boolean hideReadReceipts(Context context) {
        return context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getBoolean(HIDE_READ, false);
    }

    private static String chatKey(String userId, long peerId) {
        if (userId == null || !userId.matches("[1-9][0-9]*") || peerId == 0) return null;
        return userId + ":" + peerId;
    }

    public static ReadMode readMode(Context context, String userId, long peerId) {
        String key = chatKey(userId, peerId);
        if (key == null) return ReadMode.INHERIT;
        String value = context.getSharedPreferences(CHAT_PREFS, Context.MODE_PRIVATE)
                .getString(key, "inherit");
        if ("hide".equals(value)) return ReadMode.HIDE;
        if ("send".equals(value)) return ReadMode.SEND;
        return ReadMode.INHERIT;
    }

    public static boolean canSetReadMode(String userId, long peerId) {
        return chatKey(userId, peerId) != null;
    }

    public static void setReadMode(Context context, String userId, long peerId, ReadMode mode) {
        String key = chatKey(userId, peerId);
        if (key == null || mode == null) return;
        android.content.SharedPreferences.Editor editor = context.getSharedPreferences(CHAT_PREFS, Context.MODE_PRIVATE).edit();
        if (mode == ReadMode.INHERIT) editor.remove(key);
        else editor.putString(key, mode == ReadMode.HIDE ? "hide" : "send");
        editor.apply();
    }

    public static boolean hideReadReceipts(Context context, String userId, long peerId) {
        ReadMode mode = readMode(context, userId, peerId);
        return mode == ReadMode.INHERIT ? hideReadReceipts(context) : mode == ReadMode.HIDE;
    }

    public static void setHideReadReceipts(Context context, boolean hide) {
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putBoolean(HIDE_READ, hide).apply();
    }

    /** Typing status is sent by default; the switch and per-dialog overrides only hide it. */
    public static boolean hideTyping(Context context) {
        return context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getBoolean(HIDE_TYPING, false);
    }

    public static void setHideTyping(Context context, boolean hide) {
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putBoolean(HIDE_TYPING, hide).apply();
    }

    public static boolean canSetTyping(String userId, long peerId) {
        return chatKey(userId, peerId) != null;
    }

    /** null when the dialog follows the global switch. */
    public static Boolean typingOverride(Context context, String userId, long peerId) {
        String key = chatKey(userId, peerId);
        if (key == null) return null;
        SharedPreferences overrides = context.getSharedPreferences(TYPING_PREFS, Context.MODE_PRIVATE);
        return overrides.contains(key) ? overrides.getBoolean(key, false) : null;
    }

    public static void setTypingHidden(Context context, String userId, long peerId, boolean hidden) {
        String key = chatKey(userId, peerId);
        if (key == null) return;
        context.getSharedPreferences(TYPING_PREFS, Context.MODE_PRIVATE).edit().putBoolean(key, hidden).apply();
    }

    public static boolean hideTyping(Context context, String userId, long peerId) {
        Boolean override = typingOverride(context, userId, peerId);
        return override != null ? override : hideTyping(context);
    }
}
