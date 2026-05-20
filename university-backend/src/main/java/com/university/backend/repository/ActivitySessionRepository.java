package com.university.backend.repository;

import com.university.backend.entity.ActivitySession;
import org.springframework.data.jpa.repository.JpaRepository;

import java.time.LocalDateTime;
import java.util.List;
import java.util.Optional;

public interface ActivitySessionRepository extends JpaRepository<ActivitySession, Integer> {
    List<ActivitySession> findByTeacherUserId(Integer teacherId);
    List<ActivitySession> findByGroupGroupId(Integer groupId);
    Optional<ActivitySession> findByQrToken(String qrToken);

    Optional<ActivitySession> findFirstByTimetableSlotIdAndStartTimeGreaterThanEqualAndStartTimeLessThan(
            Integer timetableSlotId, LocalDateTime from, LocalDateTime to);

    /**
     * Sessions the scheduler should close out: ended, not cancelled, not yet
     * finalized. Bounded by a lower bound so we don't reprocess history every
     * tick if the column was added late.
     */
    List<ActivitySession> findByAttendanceFinalizedFalseAndIsCancelledFalseAndEndTimeBetween(
            LocalDateTime lower, LocalDateTime upper);
}
