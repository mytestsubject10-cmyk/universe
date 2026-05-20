package com.university.backend.repository;

import com.university.backend.entity.AssignmentSubmission;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;
import java.util.Optional;

public interface AssignmentSubmissionRepository extends JpaRepository<AssignmentSubmission, Integer> {
    Optional<AssignmentSubmission> findByAssignmentAssignmentIdAndStudentUserId(
            Integer assignmentId, Integer studentId);

    List<AssignmentSubmission> findByAssignmentAssignmentIdOrderBySubmittedAtAsc(Integer assignmentId);

    List<AssignmentSubmission> findByStudentUserIdOrderBySubmittedAtDesc(Integer studentId);

    long countByAssignmentAssignmentId(Integer assignmentId);

    /** Used by FileAccessAuthorizer to identify the submission that owns a file. */
    Optional<AssignmentSubmission> findByFileUrl(String fileUrl);
}
