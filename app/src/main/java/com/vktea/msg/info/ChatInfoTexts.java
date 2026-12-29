package com.vktea.msg.info;

import android.content.Context;

import com.vktea.R;

/** Общие тексты ошибок экранов беседы. */
final class ChatInfoTexts {
    private ChatInfoTexts() { }

    /** @param withCode текст с кодом VK, @param plain текст прочих отказов без кода. */
    static String error(Context context, int withCode, int plain, ChatInfoError error) {
        if (error.apiCode > 0) return context.getString(withCode, error.apiCode);
        switch (error.kind) {
            case NETWORK: return context.getString(R.string.chat_info_error_network);
            case AUTH: return context.getString(R.string.chat_info_error_auth);
            case ACCESS: return context.getString(R.string.chat_info_error_access);
            default: return context.getString(plain);
        }
    }
}
