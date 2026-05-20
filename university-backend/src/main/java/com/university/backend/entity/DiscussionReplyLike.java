package com.university.backend.entity;

import jakarta.persistence.*;
import java.io.Serializable;
import java.time.LocalDateTime;
import java.util.Objects;

/**
 * One row per (reply, user) pair. A user can like a given reply at most once;
 * "unliking" is just deleting the row.
 *
 * Composite PK on (reply_id, user_id) enforces the uniqueness at the DB
 * level, so even concurrent double-clicks can't produce duplicate rows.
 */
@Entity
@Table(name = "discussion_reply_likes", schema = "uni_sys")
@IdClass(DiscussionReplyLike.PK.class)
public class DiscussionReplyLike {

    @Id
    @Column(name = "reply_id")
    private Integer replyId;

    @Id
    @Column(name = "user_id")
    private Integer userId;

    @Column(name = "created_at")
    private LocalDateTime createdAt;

    public DiscussionReplyLike(Integer replyId, Integer userId) {
        this.replyId = replyId;
        this.userId  = userId;
        this.createdAt = LocalDateTime.now();
    }

    /** Composite primary-key class required by @IdClass. */
    public static class PK implements Serializable {
        private Integer replyId;
        private Integer userId;

        @Override public boolean equals(Object o) {
            if (this == o) return true;
            if (!(o instanceof PK pk)) return false;
            return Objects.equals(replyId, pk.replyId) && Objects.equals(userId, pk.userId);
        }
        @Override public int hashCode() { return Objects.hash(replyId, userId); }
    }

    public DiscussionReplyLike() {}

    public Integer getReplyId() { return replyId; }
    public void setReplyId(Integer replyId) { this.replyId = replyId; }

    public Integer getUserId() { return userId; }
    public void setUserId(Integer userId) { this.userId = userId; }

    public LocalDateTime getCreatedAt() { return createdAt; }
    public void setCreatedAt(LocalDateTime createdAt) { this.createdAt = createdAt; }

}
