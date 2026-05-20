package com.university.backend.repository;

import com.university.backend.entity.ChatMessage;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.List;

public interface ChatMessageRepository extends JpaRepository<ChatMessage, Integer> {

    // FIX: JOIN FETCH m.sender so that accessing m.getSender() inside the
    // service stream never fires an extra SELECT. Previously the sender was
    // lazy-loaded per message, producing N additional queries.
    @Query("""
        SELECT m FROM ChatMessage m
        JOIN FETCH m.sender
        WHERE m.channel.channelId = :channelId
          AND m.deleted = false
        ORDER BY m.sentAt ASC
        """)
    List<ChatMessage> findByChannelChannelIdAndDeletedFalseOrderBySentAtAsc(
            @Param("channelId") Integer channelId);

    // Used by getMyChannels() to load the last message for ALL channels in a
    // single query instead of one full message-list query per channel.
    // The subquery picks the latest sentAt per channel; the outer query joins
    // back to get the full row plus the sender in one shot.
    @Query("""
        SELECT m FROM ChatMessage m
        JOIN FETCH m.sender
        WHERE m.channel.channelId IN :channelIds
          AND m.deleted = false
          AND m.sentAt = (
              SELECT MAX(m2.sentAt) FROM ChatMessage m2
              WHERE m2.channel.channelId = m.channel.channelId
                AND m2.deleted = false
          )
        """)
    List<ChatMessage> findLastMessagePerChannel(@Param("channelIds") List<Integer> channelIds);

    // Convenience alias kept for any callers that used the old name.
    default List<ChatMessage> findByChannelChannelIdAndDeletedFalse(Integer channelId) {
        return findByChannelChannelIdAndDeletedFalseOrderBySentAtAsc(channelId);
    }

    /** Used by FileAccessAuthorizer to identify the message that owns a file. */
    java.util.Optional<ChatMessage> findByAttachmentUrl(String attachmentUrl);
}
