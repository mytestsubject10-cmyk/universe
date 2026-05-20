package com.university.backend.repository;

import com.university.backend.entity.DiscussionThread;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;

public interface DiscussionThreadRepository extends JpaRepository<DiscussionThread, Integer> {
    List<DiscussionThread> findByDeletedFalseOrderByCreatedAtDesc();
    List<DiscussionThread> findByTagAndDeletedFalseOrderByCreatedAtDesc(String tag);

    /** Used by FileAccessAuthorizer to identify the thread that owns a file. */
    java.util.Optional<DiscussionThread> findByAttachmentUrl(String attachmentUrl);
}
