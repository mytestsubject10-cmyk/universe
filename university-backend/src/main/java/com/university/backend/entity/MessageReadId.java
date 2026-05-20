package com.university.backend.entity;

import jakarta.persistence.Embeddable;

import java.io.Serializable;
import java.util.Objects;

/**
 * Composite primary key for {@link MessageRead}: (message_id, user_id).
 * Mirrors the shape of ChatMemberId — same pattern, same reasoning.
 */
@Embeddable
public class MessageReadId implements Serializable {

    private Integer messageId;
    private Integer userId;

    @Override
    public boolean equals(Object o) {
        if (this == o) return true;
        if (!(o instanceof MessageReadId other)) return false;
        return Objects.equals(messageId, other.messageId)
            && Objects.equals(userId, other.userId);
    }

    @Override
    public int hashCode() {
        return Objects.hash(messageId, userId);
    }

    public MessageReadId() {}

    public MessageReadId(Integer messageId, Integer userId) {
        this.messageId = messageId;
        this.userId = userId;
    }

    public Integer getMessageId() { return messageId; }
    public void setMessageId(Integer messageId) { this.messageId = messageId; }

    public Integer getUserId() { return userId; }
    public void setUserId(Integer userId) { this.userId = userId; }

}
