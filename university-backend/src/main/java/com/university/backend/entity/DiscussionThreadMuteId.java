package com.university.backend.entity;

import java.io.Serializable;
import java.util.Objects;

/** Composite PK for discussion_thread_mutes = (thread, user). */
public class DiscussionThreadMuteId implements Serializable {

    private Integer thread;
    private Integer user;

    @Override public boolean equals(Object o) {
        if (this == o) return true;
        if (!(o instanceof DiscussionThreadMuteId that)) return false;
        return Objects.equals(thread, that.thread) && Objects.equals(user, that.user);
    }
    @Override public int hashCode() { return Objects.hash(thread, user); }

    public DiscussionThreadMuteId() {}

    public Integer getThread() { return thread; }
    public void setThread(Integer thread) { this.thread = thread; }

    public Integer getUser() { return user; }
    public void setUser(Integer user) { this.user = user; }

}
