package com.vktea.friends;

/** An existing VK friend list, never a locally invented category. */
public final class FriendList {
    public final long id;
    public final String name;

    public FriendList(long id, String name) {
        if (id < 0 || name == null || name.trim().isEmpty()) throw new IllegalArgumentException("Invalid friend list");
        this.id = id;
        this.name = name.trim();
    }
}
