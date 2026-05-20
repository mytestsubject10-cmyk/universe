package com.university.backend.repository;

import com.university.backend.entity.DiscussionReply;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;

public interface DiscussionReplyRepository extends JpaRepository<DiscussionReply, Integer> {
    List<DiscussionReply> findByThreadThreadIdAndDeletedFalseOrderByCreatedAtAsc(Integer threadId);
    long countByThreadThreadIdAndDeletedFalse(Integer threadId);

    /** Did this user post at least one (non-deleted) reply on this thread? */
    boolean existsByThreadThreadIdAndAuthorUserIdAndDeletedFalse(Integer threadId, Integer authorUserId);

    /** Used by FileAccessAuthorizer to identify the reply that owns a file. */
    java.util.Optional<DiscussionReply> findByAttachmentUrl(String attachmentUrl);
}
