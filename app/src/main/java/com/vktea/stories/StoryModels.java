package com.vktea.stories;

import java.util.Collections;
import java.util.List;

/** Данные просмотрщика историй: владельцы и их истории в том порядке, в каком их вернул VK. */
public final class StoryModels {
    public static final String PHOTO = "photo";
    public static final String VIDEO = "video";

    private StoryModels() { }

    /** Одна история владельца. */
    public static final class Story {
        public final long id;
        public final long ownerId;
        /** {@link #PHOTO} или {@link #VIDEO}. */
        public final String type;
        public final long date;
        public final boolean seen;
        /** История больше недоступна: показываем заглушку и сразу идём дальше. */
        public final boolean expired;
        public final String accessKey;
        /** Большой снимок для показа и маленький для размытой подложки. */
        public final String photoUrl;
        public final String previewUrl;
        /** Адрес видеофайла и кадр, который показывается до старта. */
        public final String videoUrl;
        public final String firstFrame;
        public final long durationMs;

        public Story(long id, long ownerId, String type, long date, boolean seen, boolean expired,
                     String accessKey, String photoUrl, String previewUrl, String videoUrl,
                     String firstFrame, long durationMs) {
            this.id = id;
            this.ownerId = ownerId;
            this.type = type;
            this.date = date;
            this.seen = seen;
            this.expired = expired;
            this.accessKey = accessKey;
            this.photoUrl = photoUrl;
            this.previewUrl = previewUrl;
            this.videoUrl = videoUrl;
            this.firstFrame = firstFrame;
            this.durationMs = durationMs;
        }

        public boolean isVideo() { return VIDEO.equals(type); }

        /** Ссылка, которой можно поделиться в сообщении. */
        public String link() { return "https://vk.com/story" + ownerId + "_" + id; }
    }

    /** Владелец историй: человек или сообщество. */
    public static final class Owner {
        public final long id;
        public final String name;
        public final String photo;
        public final boolean group;
        public final List<Story> stories;

        Owner(long id, String name, String photo, boolean group, List<Story> stories) {
            this.id = id;
            this.name = name;
            this.photo = photo;
            this.group = group;
            this.stories = Collections.unmodifiableList(stories);
        }

        public boolean group() { return group; }

        public boolean hasStories() { return !stories.isEmpty(); }

        private volatile boolean viewed;

        /** Истории владельца уже показаны: кольцо в ленте становится серым. */
        public boolean viewed() {
            if (viewed) return true;
            for (Story story : stories) if (!story.seen) return false;
            return true;
        }

        /** Отмечает владельца просмотренным, не дожидаясь ответа сервера. */
        void markViewed() { viewed = true; }

        /** Показ начинаем с первой непросмотренной, чтобы не листовать заново виденное. */
        public int firstUnseen() {
            for (int index = 0; index < stories.size(); index++) if (!stories.get(index).seen) return index;
            return 0;
        }
    }

    /** Все владельцы, чьи истории есть в ответе. */
    public static final class StoryFeed {
        public final List<Owner> owners;

        StoryFeed(List<Owner> owners) { this.owners = Collections.unmodifiableList(owners); }

        public boolean isEmpty() { return owners.isEmpty(); }

        /** @return индекс владельца или 0, если его в ответе не было. */
        public int indexOf(long ownerId) {
            for (int index = 0; index < owners.size(); index++) if (owners.get(index).id == ownerId) return index;
            return 0;
        }
    }
}
