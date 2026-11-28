package com.vktea.msg;

import android.content.Context;
import android.widget.Toast;

import androidx.appcompat.app.AlertDialog;

import com.vktea.R;
import com.vktea.auth.Session;

/** Local read-receipt override. It never sends a VK request by itself. */
final class ChatPrivacyDialog {
    private ChatPrivacyDialog() { }

    static void show(Context context, String userId, long sessionGeneration, long peerId) {
        if (!validSession(context, userId, sessionGeneration, peerId)) {
            Toast.makeText(context, R.string.chat_privacy_session_changed, Toast.LENGTH_SHORT).show();
            return;
        }
        ChatPrivacyPreferences.ReadMode current = ChatPrivacyPreferences.readMode(context, userId, peerId);
        new AlertDialog.Builder(context)
                .setTitle(R.string.chat_privacy_title)
                .setSingleChoiceItems(R.array.chat_privacy_options, current.ordinal(), (dialog, which) -> {
                    if (!validSession(context, userId, sessionGeneration, peerId)) {
                        Toast.makeText(context, R.string.chat_privacy_session_changed, Toast.LENGTH_SHORT).show();
                    } else if (which >= 0 && which < ChatPrivacyPreferences.ReadMode.values().length) {
                        ChatPrivacyPreferences.setReadMode(context, userId, peerId,
                                ChatPrivacyPreferences.ReadMode.values()[which]);
                    }
                    dialog.dismiss();
                })
                .setNegativeButton(android.R.string.cancel, null)
                .show();
    }

    private static boolean validSession(Context context, String userId, long generation, long peerId) {
        Session.Snapshot current = Session.snapshot(context);
        return current.generation == generation && current.token != null && !current.token.isEmpty()
                && userId != null && userId.equals(current.userId)
                && ChatPrivacyPreferences.canSetReadMode(userId, peerId);
    }
}
