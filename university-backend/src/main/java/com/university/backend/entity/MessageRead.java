package com.university.backend.entity;

import jakarta.persistence.*;

import java.time.LocalDateTime;

/**
 * Per-user read receipt for an individual chat message. Existence of the row
 * means "this user has read this message". Mapped to the pre-existing
 * `uni_sys.message_reads` table with composite PK (message_id, user_id).
 *
 * We deliberately don't store a "read flag" on ChatMessage itself — in a
 * group channel each message can be read by some members and not by others,
 * so per-user receipts are the only correct model.
 */
@Entity
@Table(name = "message_reads", schema = "uni_sys")
public class MessageRead {

    @EmbeddedId
    private MessageReadId id;

    @ManyToOne(fetch = FetchType.LAZY)
    @MapsId("messageId")
    @JoinColumn(name = "message_id", nullable = false)
    private ChatMessage message;

    @ManyToOne(fetch = FetchType.LAZY)
    @MapsId("userId")
    @JoinColumn(name = "user_id", nullable = false)
    private User user;

    @Column(name = "read_at")
    private LocalDateTime readAt;

    public MessageRead() {}

    public MessageReadId getId() { return id; }
    public void setId(MessageReadId id) { this.id = id; }

    public ChatMessage getMessage() { return message; }
    public void setMessage(ChatMessage message) { this.message = message; }

    public User getUser() { return user; }
    public void setUser(User user) { this.user = user; }

    public LocalDateTime getReadAt() { return readAt; }
    public void setReadAt(LocalDateTime readAt) { this.readAt = readAt; }

}
