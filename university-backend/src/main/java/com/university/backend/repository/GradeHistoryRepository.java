package com.university.backend.repository;

import com.university.backend.entity.GradeHistory;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.List;

public interface GradeHistoryRepository extends JpaRepository<GradeHistory, Integer> {

    /**
     * Audit trail for a specific grade, oldest first.
     *
     * JOIN FETCH on grade.module, grade.student, and changedBy so the service's
     * historyToMap() never triggers a lazy fetch per row. Without this we'd see
     * 3 extra SELECTs per history row (grade, student, editor) — N+1 in the
     * "list 30 changes" case.
     */
    @Query("""
        SELECT h FROM GradeHistory h
        JOIN FETCH h.grade g
        JOIN FETCH g.module
        JOIN FETCH g.student
        LEFT JOIN FETCH h.changedBy
        WHERE g.gradeId = :gradeId
        ORDER BY h.changedAt ASC
        """)
    List<GradeHistory> findByGradeGradeIdOrderByChangedAtAsc(@Param("gradeId") Integer gradeId);

    /**
     * All history rows for a given student, newest first. Used by the admin
     * grade-audit page and by a student viewing their own grade history.
     * Same JOIN FETCH reasoning as above.
     */
    @Query("""
        SELECT h FROM GradeHistory h
        JOIN FETCH h.grade g
        JOIN FETCH g.module
        JOIN FETCH g.student s
        LEFT JOIN FETCH h.changedBy
        WHERE s.userId = :studentId
        ORDER BY h.changedAt DESC
        """)
    List<GradeHistory> findByGradeStudentUserIdOrderByChangedAtDesc(@Param("studentId") Integer studentId);

    /**
     * All history rows for a given module, newest first. Used by the admin
     * grade-audit page's "By module" tab.  JOIN FETCH pattern mirrors the
     * per-student query above — same N+1 reasoning.
     */
    @Query("""
        SELECT h FROM GradeHistory h
        JOIN FETCH h.grade g
        JOIN FETCH g.module m
        JOIN FETCH g.student
        LEFT JOIN FETCH h.changedBy
        WHERE m.moduleId = :moduleId
        ORDER BY h.changedAt DESC
        """)
    List<GradeHistory> findByGradeModuleModuleIdOrderByChangedAtDesc(@Param("moduleId") Integer moduleId);

    /**
     * Most recent grade changes across the whole system. Drives the admin
     * audit page's "Recent activity" tab so the admin can spot suspicious
     * editing patterns without picking a student first. Pageable so the
     * caller controls how many rows come back.
     */
    @Query("""
        SELECT h FROM GradeHistory h
        JOIN FETCH h.grade g
        JOIN FETCH g.module
        JOIN FETCH g.student
        LEFT JOIN FETCH h.changedBy
        ORDER BY h.changedAt DESC
        """)
    List<GradeHistory> findRecent(Pageable pageable);
}
