package com.vktea.msg.info;

import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** Модели экрана беседы. Без Android, чтобы проверять их обычными тестами. */
public final class ChatInfoModels {
    private ChatInfoModels() { }

    /** Тип материала; для фото, видео, аудио и файлов совпадает с media_type у messages.getHistoryAttachments. */
    public static final String PHOTO = "photo";
    public static final String VIDEO = "video";
    public static final String AUDIO = "audio";
    public static final String LINK = "link";
    public static final String FILE = "doc";

    /** Беседа или личная переписка: название, обложка и права текущего пользователя. */
    public static final class ChatInfo {
        public final long peerId;
        public final String title;
        /** Обложка беседы или фото собеседника, если они есть. */
        public final String photo;
        /** in, left или kicked - как ответил VK; для личной переписки всегда in. */
        public final String state;
        public final int membersCount;
        public final boolean admin, owner;
        public final List<Long> adminIds;

        public ChatInfo(long peerId, String title, String photo, String state, int membersCount,
                        boolean admin, boolean owner, List<Long> adminIds) {
            this.peerId = peerId;
            this.title = title == null ? "" : title;
            this.photo = photo == null ? "" : photo;
            this.state = state == null ? "" : state;
            this.membersCount = Math.max(0, membersCount);
            this.admin = admin;
            this.owner = owner;
            this.adminIds = Collections.unmodifiableList(new ArrayList<>(adminIds));
        }

        public boolean chat() { return peerId >= 2_000_000_000L; }
        /** Я в беседе: вышел или исключён, значит только просмотр материалов и возвращение. */
        public boolean member() { return "in".equals(state); }
    }

    /** Анкета из ответа VK: участник беседы или тот, кто его пригласил. */
    public static final class Person {
        public static final int SEX_UNKNOWN = 0, FEMALE = 1, MALE = 2;
        public final long id;
        public final String name, photo;
        public final int sex;
        public final boolean online;

        public Person(long id, String name, String photo, int sex, boolean online) {
            this.id = id;
            this.name = name == null ? "" : name;
            this.photo = photo == null ? "" : photo;
            this.sex = sex == FEMALE || sex == MALE ? sex : SEX_UNKNOWN;
            this.online = online;
        }
    }

    /** Участник беседы; id < 0, если участник - сообщество. */
    public static final class Member {
        public final long id;
        public final String name, photo;
        public final boolean admin, owner;
        public final boolean online;
        /** Кто пригласил; 0, когда VK не сказал (создатель или ограничения прав). */
        public final long invitedBy;

        public Member(long id, String name, String photo, boolean admin, boolean owner, boolean online,
                      long invitedBy) {
            this.id = id;
            this.name = name == null ? "" : name;
            this.photo = photo == null ? "" : photo;
            this.admin = admin;
            this.owner = owner;
            this.online = online;
            this.invitedBy = invitedBy;
        }

        public boolean group() { return id < 0; }
    }

    /** Участники беседы одним списком. */
    public static final class Members {
        public final List<Member> items;
        /** Анкеты из ответа VK: сами участники и те, кто их пригласил. */
        public final Map<Long, Person> people;
        /** Сколько участников насчитал VK. */
        public final int count;
        /** VK вернул меньше участников, чем насчитал: список обрезан. */
        public final boolean truncated;

        public Members(List<Member> items, Map<Long, Person> people, int count, boolean truncated) {
            this.items = Collections.unmodifiableList(new ArrayList<>(items));
            this.people = Collections.unmodifiableMap(new LinkedHashMap<>(people));
            this.count = Math.max(0, count);
            this.truncated = truncated;
        }

        public Member byId(long id) {
            for (Member member : items) if (member.id == id) return member;
            return null;
        }

        public Person inviter(Member member) {
            return member == null || member.invitedBy == 0 ? null : people.get(member.invitedBy);
        }
    }

    /** Одна строка списка материалов: фото, видео, аудио, ссылка или файл. */
    public static final class Material {
        public final String type;
        public final long id, ownerId;
        /** Сообщение, в котором пришло вложение; 0, если VK не назвал. */
        public final int messageId;
        public final long date, size;
        public final int duration, width, height;
        public final String title;
        /** Вторая строка: исполнитель у аудио, описание у ссылки. */
        public final String subtitle;
        /** Куда вести: самое большое фото, страница видео, адрес ссылки, файл. У аудио - адрес записи. */
        public final String url;
        public final String thumb;
        public final String accessKey;
        public final String ext;

        public Material(String type, long id, long ownerId, int messageId, long date, long size, int duration,
                        int width, int height, String title, String subtitle, String url, String thumb,
                        String accessKey, String ext) {
            this.type = type;
            this.id = id;
            this.ownerId = ownerId;
            this.messageId = messageId;
            this.date = date;
            this.size = Math.max(0, size);
            this.duration = Math.max(0, duration);
            this.width = Math.max(0, width);
            this.height = Math.max(0, height);
            this.title = title == null ? "" : title;
            this.subtitle = subtitle == null ? "" : subtitle;
            this.url = url == null ? "" : url;
            this.thumb = thumb == null ? "" : thumb;
            this.accessKey = accessKey == null ? "" : accessKey;
            this.ext = ext == null ? "" : ext;
        }
    }

    /** Страница списка. */
    public static final class Page<T> {
        public final List<T> items;
        /** Сколько всего, если VK сказал; иначе -1. */
        public final int count;
        /** Курсор следующей страницы (start_from); пустой, если дальше страниц нет. */
        public final String nextFrom;
        public final boolean hasMore;

        public Page(List<T> items, int count, String nextFrom, boolean hasMore) {
            this.items = Collections.unmodifiableList(new ArrayList<>(items));
            this.count = count;
            this.nextFrom = nextFrom == null ? "" : nextFrom;
            this.hasMore = hasMore;
        }

        public static <T> Page<T> empty() { return new Page<>(Collections.<T>emptyList(), 0, "", false); }
    }
}
