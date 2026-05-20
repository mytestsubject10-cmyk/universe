package com.university.backend.entity;

import jakarta.persistence.*;
import java.time.LocalDateTime;

@Entity
@Table(name = "discussion_thread_mutes", schema = "uni_sys")
@IdClass(DiscussionThreadMuteId.class)
public class DiscussionThreadMute {

    @Id @ManyToOne(fetch = FetchType.LAZY) @JoinColumn(name = "thread_id")
    private DiscussionThread thread;

    @Id @ManyToOne(fetch = FetchType.LAZY) @JoinColumn(name = "user_id")
    private User user;

    @Column(name = "muted_at", nullable = false)
    private LocalDateTime mutedAt;

    public DiscussionThreadMute() {}
    public DiscussionThreadMute(DiscussionThread thread, User user, LocalDateTime mutedAt) {
        this.thread = thread; this.user = user; this.mutedAt = mutedAt;
    }

    public static Builder builder() { return new Builder(); }
    public static class Builder {
        private final DiscussionThreadMute r = new DiscussionThreadMute();
        public Builder thread(DiscussionThread v){ r.thread = v; return this; }
        public Builder user(User v)              { r.user = v; return this; }
        public Builder mutedAt(LocalDateTime v)  { r.mutedAt = v; return this; }
        public DiscussionThreadMute build()      { return r; }
    }

    public DiscussionThread getThread() { return thread; }
    public void setThread(DiscussionThread thread) { this.thread = thread; }
    public User getUser() { return user; }
    public void setUser(User user) { this.user = user; }
    public LocalDateTime getMutedAt() { return mutedAt; }
    public void setMutedAt(LocalDateTime mutedAt) { this.mutedAt = mutedAt; }
}
