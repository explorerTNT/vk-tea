package com.vktea.msg.info;

import android.content.Context;

import com.vktea.msg.ChatMessage;
import com.vktea.msg.info.ChatInfoModels.ChatInfo;
import com.vktea.msg.info.ChatInfoModels.Material;
import com.vktea.msg.info.ChatInfoModels.Members;
import com.vktea.msg.info.ChatInfoModels.Page;

/** Данные экрана беседы: чтение и изменения. Реализация не логирует ответы и не повторяет изменения. */
public interface ChatInfoRepository extends AutoCloseable {
    interface Callback<T> {
        void success(T value);
        void error(ChatInfoError error);
    }

    static ChatInfoRepository create(Context context) {
        return new VkChatInfoRepository(context.getApplicationContext());
    }

    /** Беседа или личная переписка: название, обложка и мои права. */
    void info(long peerId, Callback<ChatInfo> callback);

    /** Все участники беседы; сам создатель и администраторы идут первыми. */
    void members(long peerId, Callback<Members> callback);

    /** messages.addChatUser. */
    void invite(long peerId, long userId, Callback<Boolean> callback);

    /** messages.removeChatUser; для выхода из беседы передаётся собственный id. */
    void remove(long peerId, long memberId, Callback<Boolean> callback);

    /** messages.setAdmin: назначить или снять администратора. VK разрешает это только создателю беседы. */
    void setAdmin(long peerId, long userId, boolean admin, Callback<Boolean> callback);

    /** messages.editChat. */
    void rename(long peerId, String title, Callback<Boolean> callback);

    /**
     * account.setSilenceMode.
     * @param sound слышен ли звук уведомления
     * @param untilEpochSeconds до какой секунды молчать; 0 - без ограничения, -1 - навсегда
     */
    void mute(long peerId, boolean sound, long untilEpochSeconds, Callback<Boolean> callback);

    /** messages.getHistoryAttachments; @param startFrom курсор прошлой страницы, для ссылки - оба курсора через "|". */
    void materials(long peerId, String type, String startFrom, Callback<Page<Material>> callback);

    /** messages.search внутри переписки; результат читается от новых к старым. */
    void search(long peerId, String query, int offset, Callback<Page<ChatMessage>> callback);

    @Override void close();
}
