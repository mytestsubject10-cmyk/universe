package com.university.backend.repository;

import com.university.backend.entity.GradeSubmissionRequest;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.List;
import java.util.Optional;

public interface GradeSubmissionRequestRepository
        extends JpaRepository<GradeSubmissionRequest, Integer> {

    /** All requests assigned to a teacher (active and done). */
    List<GradeSubmissionRequest> findByTeacherUserIdOrderByCreatedAtDesc(Integer teacherId);

    /** All PENDING requests assigned to a teacher — used for the dashboard counter. */
    List<GradeSubmissionRequest> findByTeacherUserIdAndStatus(
            Integer teacherId, GradeSubmissionRequest.Status status);

    /** Check if a request already exists for this teacher+module+semester. */
    Optional<GradeSubmissionRequest> findByTeacherUserIdAndModuleModuleIdAndSemester(
            Integer teacherId, Integer moduleId, Integer semester);

    /** All requests — used by the admin panel. */
    @Query("""
        SELECT r FROM GradeSubmissionRequest r
        LEFT JOIN FETCH r.teacher
        LEFT JOIN FETCH r.module
        ORDER BY r.createdAt DESC
        """)
    List<GradeSubmissionRequest> findAllWithDetails();

    /** Count pending requests per teacher — lightweight dashboard query. */
    @Query("""
        SELECT COUNT(r) FROM GradeSubmissionRequest r
        WHERE r.teacher.userId = :teacherId
          AND r.status = 'PENDING'
        """)
    long countPendingForTeacher(@Param("teacherId") Integer teacherId);
}
