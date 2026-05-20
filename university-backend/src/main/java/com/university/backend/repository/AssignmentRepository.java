package com.university.backend.repository;

import com.university.backend.entity.Assignment;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;

public interface AssignmentRepository extends JpaRepository<Assignment, Integer> {
    /** Teacher's own assignments, newest first. */
    List<Assignment> findByTeacherUserIdAndDeletedFalseOrderByDueAtDesc(Integer teacherId);

    /** Module-wide listing — used by admin and teacher overview. */
    List<Assignment> findByModuleModuleIdAndDeletedFalseOrderByDueAtDesc(Integer moduleId);

    /** Admin: every published, non-deleted assignment. */
    List<Assignment> findByDeletedFalseAndPublishedTrueOrderByDueAtDesc();

    /** Used by FileAccessAuthorizer to identify the assignment that owns a file. */
    java.util.Optional<Assignment> findByAttachmentUrl(String attachmentUrl);
}
