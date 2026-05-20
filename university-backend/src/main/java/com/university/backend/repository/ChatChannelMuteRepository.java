package com.university.backend.repository;

import com.university.backend.entity.ChatChannelMute;
import com.university.backend.entity.ChatChannelMuteId;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.Collection;
import java.util.List;

public interface ChatChannelMuteRepository
        extends JpaRepository<ChatChannelMute, ChatChannelMuteId> {

    boolean existsByChannelChannelIdAndUserUserId(Integer channelId, Integer userId);

    void deleteByChannelChannelIdAndUserUserId(Integer channelId, Integer userId);

    /** Used in fan-out: which of these candidate user ids muted this channel? */
    List<ChatChannelMute> findByChannelChannelIdAndUserUserIdIn(
            Integer channelId, Collection<Integer> userIds);

    /** Used by the channel list to render the mute icon next to each row. */
    List<ChatChannelMute> findByUserUserId(Integer userId);
}
