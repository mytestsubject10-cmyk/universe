package com.university.backend.repository;

import com.university.backend.entity.Attendance;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.time.LocalDateTime;
import java.util.List;
import java.util.Optional;

public interface AttendanceRepository extends JpaRepository<Attendance, Integer> {
    List<Attendance> findBySessionSessionId(Integer sessionId);
    List<Attendance> findByStudentUserId(Integer studentId);
    Optional<Attendance> findBySessionSessionIdAndStudentUserId(Integer sessionId, Integer studentId);

    /** Used by the admin log: chronological view by session end-time window. */
    List<Attendance> findBySessionEndTimeBetweenOrderBySessionEndTimeDesc(
            LocalDateTime from, LocalDateTime to);

    /** Used by FileAccessAuthorizer to identify the attendance row that owns a justification document. */
    Optional<Attendance> findByDocumentPath(String documentPath);

    /**
     * Count the absences a student has racked up for one specific module in a
     * specific date window (typically a single semester). The grading rule
     * counts every absence regardless of justification — that's why we accept
     * {@code ABSENT}, {@code EXCUSED}, and {@code PENDING_REVIEW} here.
     *
     * Used by GradeService to compute the presence component (0 or 20 /20).
     */
    @Query("""
        SELECT COUNT(a) FROM Attendance a
         WHERE a.student.userId = :studentId
           AND a.session.module.moduleId = :moduleId
           AND a.session.startTime >= :from
           AND a.session.startTime <  :to
           AND a.status IN ('ABSENT', 'EXCUSED', 'PENDING_REVIEW')
        """)
    long countAbsencesForModuleInWindow(
            @Param("studentId") Integer studentId,
            @Param("moduleId")  Integer moduleId,
            @Param("from")      LocalDateTime from,
            @Param("to")        LocalDateTime to);
}
