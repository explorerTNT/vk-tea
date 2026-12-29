package com.vktea.msg.info;

import com.vktea.msg.info.ChatInfoModels.ChatInfo;
import com.vktea.msg.info.ChatInfoModels.Member;
import com.vktea.msg.info.ChatInfoModels.Members;
import com.vktea.msg.info.ChatInfoModels.Person;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** Одни и те же участники беседы для всех проверок экрана. */
final class ChatInfoFixtures {
    static final long PEER = 2_000_000_007L, ME = 42L;

    private ChatInfoFixtures() { }

    static ChatInfo chat(boolean owner, boolean admin) {
        return new ChatInfo(PEER, "Synthetic room", "", "in", 5, admin, owner, Arrays.asList(8L));
    }

    /** Создатель 7, администратор 8, я (42, пригласил создатель), 9 пригласил я, 10 пригласил создатель. */
    static List<Member> people(boolean withMe) {
        List<Member> people = new ArrayList<>();
        people.add(new Member(10, "Invited by owner", "", false, false, false, 7));
        people.add(new Member(7, "Owner", "", false, true, true, 0));
        people.add(new Member(42, "Me", "", false, false, false, 7));
        people.add(new Member(9, "Invited by me", "", false, false, true, 42));
        people.add(new Member(8, "Admin", "", true, false, false, 7));
        if (!withMe) people.remove(2);
        return people;
    }

    static Members members(boolean withMe) {
        Map<Long, Person> people = new LinkedHashMap<>();
        people.put(7L, new Person(7, "Owner", "", Person.MALE, true));
        people.put(42L, new Person(42, "Me", "", Person.MALE, false));
        return new Members(people(withMe), people, withMe ? 5 : 4, false);
    }

    static ChatInfoError api(int code) {
        return new ChatInfoError(ChatInfoError.Kind.ACCESS, code, 0, ChatInfoError.Hint.NONE);
    }
}
