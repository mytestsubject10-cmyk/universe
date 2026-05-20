package com.university.backend.repository;

import com.university.backend.entity.MessageRead;
import com.university.backend.entity.MessageReadId;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.List;

public interface MessageReadRepository extends JpaRepository<MessageRead, MessageReadId> {

    /**
     * IDs of messages in {@code channelId} that the user has NOT yet read AND
     * did not send themselves. Used both for the unread-count badge and as
     * the input set for bulk-inserting read receipts when the channel is
     * opened.
     *
     * Excluding own messages matches every chat client's expectation: you
     * don't get an "unread" indicator on a message you yourself sent.
     */
    @Query("""
        SELECT m.messageId FROM ChatMessage m
        WHERE m.channel.channelId = :channelId
          AND m.deleted = false
          AND m.sender.userId <> :userId
          AND NOT EXISTS (
              SELECT 1 FROM MessageRead r
              WHERE r.id.messageId = m.messageId
                AND r.id.userId = :userId
          )
        """)
    List<Integer> findUnreadMessageIds(@Param("channelId") Integer channelId,
                                       @Param("userId")    Integer userId);

    /**
     * Count of unread messages across a SET of channels for one user, returned
     * as [channelId, count] pairs. Lets getMyChannels() compute every badge in
     * one query instead of one per channel.
     */
    @Query("""
        SELECT m.channel.channelId, COUNT(m)
        FROM ChatMessage m
        WHERE m.channel.channelId IN :channelIds
          AND m.deleted = false
          AND m.sender.userId <> :userId
          AND NOT EXISTS (
              SELECT 1 FROM MessageRead r
              WHERE r.id.messageId = m.messageId
                AND r.id.userId = :userId
          )
        GROUP BY m.channel.channelId
        """)
    List<Object[]> countUnreadByChannelIds(@Param("channelIds") List<Integer> channelIds,
                                           @Param("userId")     Integer userId);
}
