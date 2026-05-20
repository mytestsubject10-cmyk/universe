package com.university.backend.entity;

import java.io.Serializable;
import java.util.Objects;

/** Composite PK for chat_channel_mutes = (channel, user). */
public class ChatChannelMuteId implements Serializable {

    private Integer channel;
    private Integer user;

    @Override public boolean equals(Object o) {
        if (this == o) return true;
        if (!(o instanceof ChatChannelMuteId that)) return false;
        return Objects.equals(channel, that.channel) && Objects.equals(user, that.user);
    }
    @Override public int hashCode() { return Objects.hash(channel, user); }

    public ChatChannelMuteId() {}

    public Integer getChannel() { return channel; }
    public void setChannel(Integer channel) { this.channel = channel; }

    public Integer getUser() { return user; }
    public void setUser(Integer user) { this.user = user; }

}
