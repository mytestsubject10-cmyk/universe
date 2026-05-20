package com.university.backend.repository;

import com.university.backend.entity.Grade;
import org.springframework.data.jpa.repository.JpaRepository;
import java.util.List;
import java.util.Optional;

public interface GradeRepository extends JpaRepository<Grade, Integer> {

    /** All grades for a student, excluding soft-deleted. */
    List<Grade> findByStudentUserIdAndDeletedFalse(Integer studentId);

    /** All grades for a student in a given academic year, excluding soft-deleted.
     *  Used by GET /grades/student/{id}?year_id=N. */
    List<Grade> findByStudentUserIdAndYearYearIdAndDeletedFalse(
            Integer studentId, Integer yearId);

    /** All grades in a module, excluding soft-deleted. */
    List<Grade> findByModuleModuleIdAndDeletedFalse(Integer moduleId);

    // CRASH FIX: Old query returned Optional but a student can have the SAME module
    // in S1 AND S2 (different semesters) — Hibernate would throw
    // IncorrectResultSizeDataAccessException when both rows exist.
    // Now includes yearId + semester to target the unique DB constraint:
    // UNIQUE (student_id, module_id, year_id, semester)
    //
    // NOTE: This query intentionally INCLUDES soft-deleted rows. Restoring a
    // previously-deleted grade should reuse the same row (and the same
    // grade_id) rather than create a duplicate that would conflict with the
    // unique constraint above.
    Optional<Grade> findByStudentUserIdAndModuleModuleIdAndYearYearIdAndSemester(
            Integer studentId, Integer moduleId, Integer yearId, Integer semester);
}
