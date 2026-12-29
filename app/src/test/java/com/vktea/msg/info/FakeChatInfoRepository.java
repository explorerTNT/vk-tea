package com.vktea.msg.info;

import com.vktea.msg.ChatMessage;
import com.vktea.msg.info.ChatInfoModels.ChatInfo;
import com.vktea.msg.info.ChatInfoModels.Material;
import com.vktea.msg.info.ChatInfoModels.Members;
import com.vktea.msg.info.ChatInfoModels.Page;

import java.util.ArrayList;
import java.util.List;

/** Репозиторий без сети: каждый вызов запоминается, ответ даёт сам тест. */
final class FakeChatInfoRepository implements ChatInfoRepository {
    final List<String> calls = new ArrayList<>();
    ChatInfoRepository.Callback<ChatInfo> info;
    ChatInfoRepository.Callback<Members> members;
    ChatInfoRepository.Callback<Boolean> action;
    ChatInfoRepository.Callback<Page<Material>> materials;
    ChatInfoRepository.Callback<Page<ChatMessage>> search;
    String materialsType, materialsFrom, searchQuery;
    int searchOffset;
    boolean closed;

    String last() { return calls.isEmpty() ? "" : calls.get(calls.size() - 1); }
    int count(String prefix) {
        int found = 0;
        for (String call : calls) if (call.startsWith(prefix)) found++;
        return found;
    }

    @Override public void info(long peerId, ChatInfoRepository.Callback<ChatInfo> callback) {
        calls.add("info " + peerId);
        info = callback;
    }
    @Override public void members(long peerId, ChatInfoRepository.Callback<Members> callback) {
        calls.add("members " + peerId);
        members = callback;
    }
    @Override public void invite(long peerId, long userId, ChatInfoRepository.Callback<Boolean> callback) {
        calls.add("invite " + userId);
        action = callback;
    }
    @Override public void remove(long peerId, long memberId, ChatInfoRepository.Callback<Boolean> callback) {
        calls.add("remove " + memberId);
        action = callback;
    }
    @Override public void setAdmin(long peerId, long userId, boolean admin,
                                   ChatInfoRepository.Callback<Boolean> callback) {
        calls.add("setAdmin " + userId + " " + admin);
        action = callback;
    }
    @Override public void rename(long peerId, String title, ChatInfoRepository.Callback<Boolean> callback) {
        calls.add("rename " + title);
        action = callback;
    }
    @Override public void mute(long peerId, boolean sound, long untilEpochSeconds,
                               ChatInfoRepository.Callback<Boolean> callback) {
        calls.add("mute " + sound + " " + untilEpochSeconds);
        action = callback;
    }
    @Override public void materials(long peerId, String type, String startFrom,
                                    ChatInfoRepository.Callback<Page<Material>> callback) {
        calls.add("materials " + type + " " + startFrom);
        materialsType = type;
        materialsFrom = startFrom;
        materials = callback;
    }
    @Override public void search(long peerId, String query, int offset,
                                 ChatInfoRepository.Callback<Page<ChatMessage>> callback) {
        calls.add("search " + query + " " + offset);
        searchQuery = query;
        searchOffset = offset;
        search = callback;
    }
    @Override public void close() { closed = true; }
}
