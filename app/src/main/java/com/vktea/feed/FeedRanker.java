package com.vktea.feed;

import java.util.Arrays;
import java.util.List;

/**
 * Порядок «популярное за последние дни» для первого экрана ленты.
 *
 * <p>Записи берутся за окно в {@link #WINDOW_SECONDS} и выстраиваются по сумме реакций
 * (лайки, комментарии, репосты). Чем старше запись, тем меньше её вес: за
 * {@link #HALF_LIFE_HOURS} часов вес уменьшается вдвое. Запись, которую уже показывали,
 * получает множитель {@link #SEEN_FACTOR}, поэтому свежие записи встают выше.</p>
 */
final class FeedRanker {

    /** Сколько времени смотрит популярный блок. */
    static final long WINDOW_SECONDS = 3 * 24 * 60 * 60;

    /** Сколько записей просим у VK для блока. */
    static final int BLOCK_SIZE = 100;

    /** Через столько часов популярность записи уменьшается вдвое. */
    static final double HALF_LIFE_HOURS = 48;

    /** Множитель для записи, которую уже показывали. */
    static final double SEEN_FACTOR = 0.25;

    /** Отвечает, показывали ли запись раньше, и запоминает показ. */
    interface Seen {
        boolean seen(String id);

        default void mark(String id) {
        }
    }

    private FeedRanker() {
    }

    /** Популярность одной записи в момент {@code now} (секунды). */
    static double score(Post post, long now, boolean seen) {
        double ageHours = Math.max(0, now - post.date) / 3600.0;
        double reactions = (double) post.likes + post.comments + post.reposts;
        return reactions * Math.pow(2, -ageHours / HALF_LIFE_HOURS) * (seen ? SEEN_FACTOR : 1);
    }

    /**
     * @return индексы исходного списка в порядке показа: по убыванию популярности, при
     * равенстве свежая запись раньше.
     */
    static int[] order(List<Post> posts, long now, Seen seen) {
        int count = posts.size();
        Integer[] indices = new Integer[count];
        double[] scores = new double[count];
        for (int i = 0; i < count; i++) {
            Post post = posts.get(i);
            String id = FeedSeen.id(post);
            indices[i] = i;
            scores[i] = score(post, now, id != null && seen.seen(id));
        }
        Arrays.sort(indices, (a, b) -> {
            int byScore = Double.compare(scores[b], scores[a]);
            if (byScore != 0) return byScore;
            return Long.compare(posts.get(b).date, posts.get(a).date);
        });
        int[] order = new int[count];
        for (int i = 0; i < count; i++) order[i] = indices[i];
        return order;
    }
}
