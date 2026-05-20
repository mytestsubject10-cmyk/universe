package com.university.backend.repository;

import com.university.backend.entity.Timetable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.time.LocalTime;
import java.util.List;

public interface TimetableRepository extends JpaRepository<Timetable, Integer> {
    List<Timetable> findBySectionSectionId(Integer sectionId);
    List<Timetable> findByGroupGroupId(Integer groupId);
    List<Timetable> findByTeacherUserId(Integer teacherId);

    /**
     * Spring Data derived method that resolves "does this teacher teach this
     * module?" without an explicit @Query. Spring generates the JPQL at
     * runtime from the method name, so the IDE's language server picks it
     * up without needing to re-parse the JPQL string — handy for avoiding
     * the "method is undefined" false positives we hit on the @Query version.
     *
     * Returns true iff at least one Timetable row exists for the pair.
     */
    boolean existsByTeacherUserIdAndModuleModuleId(Integer teacherUserId,
                                                   Integer moduleModuleId);

    /**
     * Does this teacher have ANY timetable slot for this module?
     *
     * The schema's source of truth for "who teaches what" is the timetable —
     * a teacher teaches a module iff there's at least one slot pairing them
     * with it. Used by authorization checks in GradeService, AssignmentService,
     * etc. EXISTS stops at the first hit so this stays fast even for teachers
     * with many slots.
     */
    @Query("""
        SELECT CASE WHEN COUNT(t) > 0 THEN true ELSE false END
        FROM Timetable t
        WHERE t.teacher.userId = :teacherId
          AND t.module.moduleId = :moduleId
        """)
    boolean teacherTeachesModule(@Param("teacherId") Integer teacherId,
                                 @Param("moduleId")  Integer moduleId);

    // ─── Conflict-detection finders ─────────────────────────────────────
    //
    // Each query returns rows on the same day_of_week whose [start, end)
    // window strictly overlaps the proposed [:start, :end). The expression
    //   t.startTime < :end AND t.endTime > :start
    // is the canonical "intervals overlap" test.
    //
    // Each finder optionally excludes a slot id (`:excludeSlotId = -1` ⇒ no
    // exclusion). When admin edits an existing slot, we want to ignore the
    // row being edited — otherwise it would always conflict with itself.

    @Query("""
        SELECT t FROM Timetable t
        WHERE t.room.roomId = :roomId
          AND t.dayOfWeek = :day
          AND t.startTime < :endTime
          AND t.endTime   > :startTime
          AND t.slotId   <> :excludeSlotId
        """)
    List<Timetable> findRoomConflicts(
            @Param("roomId") Integer roomId,
            @Param("day") String dayOfWeek,
            @Param("startTime") LocalTime startTime,
            @Param("endTime") LocalTime endTime,
            @Param("excludeSlotId") Integer excludeSlotId);

    @Query("""
        SELECT t FROM Timetable t
        WHERE t.teacher.userId = :teacherId
          AND t.dayOfWeek = :day
          AND t.startTime < :endTime
          AND t.endTime   > :startTime
          AND t.slotId   <> :excludeSlotId
        """)
    List<Timetable> findTeacherConflicts(
            @Param("teacherId") Integer teacherId,
            @Param("day") String dayOfWeek,
            @Param("startTime") LocalTime startTime,
            @Param("endTime") LocalTime endTime,
            @Param("excludeSlotId") Integer excludeSlotId);

    @Query("""
        SELECT t FROM Timetable t
        WHERE t.section.sectionId = :sectionId
          AND t.dayOfWeek = :day
          AND t.startTime < :endTime
          AND t.endTime   > :startTime
          AND t.slotId   <> :excludeSlotId
        """)
    List<Timetable> findSectionConflicts(
            @Param("sectionId") Integer sectionId,
            @Param("day") String dayOfWeek,
            @Param("startTime") LocalTime startTime,
            @Param("endTime") LocalTime endTime,
            @Param("excludeSlotId") Integer excludeSlotId);
}
