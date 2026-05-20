package com.university.backend.entity;

import jakarta.persistence.*;
import java.time.LocalDateTime;

@Entity
@Table(name = "chat_channel_mutes", schema = "uni_sys")
@IdClass(ChatChannelMuteId.class)
public class ChatChannelMute {

    @Id @ManyToOne(fetch = FetchType.LAZY) @JoinColumn(name = "channel_id")
    private ChatChannel channel;

    @Id @ManyToOne(fetch = FetchType.LAZY) @JoinColumn(name = "user_id")
    private User user;

    @Column(name = "muted_at", nullable = false)
    private LocalDateTime mutedAt;

    public ChatChannelMute() {}
    public ChatChannelMute(ChatChannel channel, User user, LocalDateTime mutedAt) {
        this.channel = channel; this.user = user; this.mutedAt = mutedAt;
    }

    public static Builder builder() { return new Builder(); }
    public static class Builder {
        private final ChatChannelMute r = new ChatChannelMute();
        public Builder channel(ChatChannel v) { r.channel = v; return this; }
        public Builder user(User v)           { r.user = v; return this; }
        public Builder mutedAt(LocalDateTime v){ r.mutedAt = v; return this; }
        public ChatChannelMute build()        { return r; }
    }

    public ChatChannel getChannel() { return channel; }
    public void setChannel(ChatChannel channel) { this.channel = channel; }
    public User getUser() { return user; }
    public void setUser(User user) { this.user = user; }
    public LocalDateTime getMutedAt() { return mutedAt; }
    public void setMutedAt(LocalDateTime mutedAt) { this.mutedAt = mutedAt; }
}
