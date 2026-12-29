package com.vktea.stories;

import com.vktea.stories.StoryModels.Owner;
import com.vktea.stories.StoryModels.Story;
import com.vktea.stories.StoryModels.StoryFeed;

/**
 * Где мы находимся в ленте историй. Чистая логика без времени и экрана: просмотрщик спрашивает,
 * что показывать дальше, а сам решает, когда переключаться.
 */
public final class StorySession {
    private final StoryFeed feed;
    private final boolean[] ownersSeen;
    private int owner;
    private int story;
    private boolean finished;

    /** @param startOwner владелец, на которого нажали в ленте; если его нет, начинаем с начала. */
    public StorySession(StoryFeed feed, long startOwner) {
        this.feed = feed;
        this.owner = feed.indexOf(startOwner);
        this.story = current().firstUnseen();
        this.ownersSeen = new boolean[feed.owners.size()];
        markSeen();
    }

    public StoryFeed feed() { return feed; }

    public int ownerIndex() { return owner; }

    /** Номер истории внутри текущего владельца. */
    public int storyIndex() { return story; }

    public Owner owner() { return current(); }

    /** @return текущая история или null, если просмотр закончился. */
    public Story story() { return finished ? null : current().stories.get(story); }

    public boolean finished() { return finished; }

    /** Следующая история; в конце владельца переходит к следующему владельцу. */
    public boolean next() {
        if (finished) return false;
        Owner current = current();
        if (story + 1 < current.stories.size()) {
            story++;
            markSeen();
            return true;
        }
        return nextOwner();
    }

    public boolean hasNext() {
        if (finished) return false;
        return story + 1 < current().stories.size() || owner + 1 < feed.owners.size();
    }

    public boolean hasPrevious() { return !finished && (story > 0 || owner > 0); }

    /** Предыдущая история; в начале владельца возвращает к началу предыдущего. */
    public boolean previous() {
        if (finished) return false;
        if (story > 0) {
            story--;
            return true;
        }
        if (owner == 0) return false;
        owner--;
        story = 0;
        return true;
    }

    /** Владелец закончился; показываем следующего либо завершаем просмотр. */
    public boolean nextOwner() {
        if (owner + 1 >= feed.owners.size()) {
            finished = true;
            return false;
        }
        owner++;
        story = current().firstUnseen();
        markSeen();
        return true;
    }

    /** Вызывается свайпом между страницами: начинаем нового владельца с его непросмотренных. */
    public void showOwner(int index) {
        if (index < 0 || index >= feed.owners.size()) return;
        owner = index;
        story = current().firstUnseen();
        finished = false;
        markSeen();
    }

    public boolean ownerSeen(int index) { return index >= 0 && index < ownersSeen.length && ownersSeen[index]; }

    private Owner current() { return feed.owners.get(owner); }

    private void markSeen() {
        if (owner >= 0 && owner < ownersSeen.length) ownersSeen[owner] = true;
        if (owner >= 0 && owner < feed.owners.size()) current().markViewed();
    }
}
