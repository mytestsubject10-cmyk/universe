package com.university.backend.service;

import com.university.backend.entity.*;
import com.university.backend.repository.*;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.time.LocalDateTime;
import java.util.*;

/**
 * Closes out activity sessions once their end time has passed.
 *
 * Two outcomes per session:
 *   1. Teacher generated a QR at any point during the session
 *      → every enrolled student that didn't scan is marked ABSENT.
 *   2. Teacher never generated a QR
 *      → every enrolled student is marked UNMARKED_PRESENT.
 *        Counts as present for the student's stats but is flagged so admins
 *        can see which sessions weren't properly run.
 *
 * Runs every minute. Picks up sessions that ended in the last 24h (the
 * lower bound prevents the job from rewriting decades of history if the
 * server was offline for a while; if you need to backfill manually, just
 * widen this).
 */
@Service
public class AttendanceFinalizer {

    private static final Logger log = LoggerFactory.getLogger(AttendanceFinalizer.class);

    private final ActivitySessionRepository sessionRepo;
    private final AttendanceRepository      attendanceRepo;
    private final EnrollmentRepository      enrollmentRepo;
    private final StudentProfileRepository  studentProfileRepo;
    private final UserRepository            userRepo;

    public AttendanceFinalizer(ActivitySessionRepository sessionRepo, AttendanceRepository attendanceRepo, EnrollmentRepository enrollmentRepo, StudentProfileRepository studentProfileRepo, UserRepository userRepo) {
        this.sessionRepo = sessionRepo;
        this.attendanceRepo = attendanceRepo;
        this.enrollmentRepo = enrollmentRepo;
        this.studentProfileRepo = studentProfileRepo;
        this.userRepo = userRepo;
    }


    /**
     * Run at :00 and :30 of every hour. Sessions are aligned to half-hour
     * boundaries, so this catches them right when they end. Late starts and
     * extended sessions don't matter — attendance rows carry their own
     * markedAt timestamp, and finalizeOne() guards against finalizing a
     * session whose endTime is still in the future.
     * Cron fields: second minute hour day-of-month month day-of-week.
     */
    @Scheduled(cron = "0 0,30 * * * *")
    public void finalizeEndedSessions() {
        LocalDateTime now    = LocalDateTime.now();
        LocalDateTime cutoff = now.minusHours(24);

        List<ActivitySession> due = sessionRepo
                .findByAttendanceFinalizedFalseAndIsCancelledFalseAndEndTimeBetween(cutoff, now);

        if (due.isEmpty()) return;
        log.info("AttendanceFinalizer: finalizing {} session(s)", due.size());

        for (ActivitySession s : due) {
            try {
                finalizeOne(s);
            } catch (Exception e) {
                // Don't let one bad session stop the whole batch — try again next tick.
                log.warn("AttendanceFinalizer: failed for session {}", s.getSessionId(), e);
            }
        }
    }

    @Transactional
    public void finalizeOne(ActivitySession session) {
        // Reload inside the tx so changes are flushed.
        ActivitySession s = sessionRepo.findById(session.getSessionId()).orElse(null);
        if (s == null || s.isAttendanceFinalized() || s.isCancelled()) return;
        if (s.getEndTime() != null && s.getEndTime().isAfter(LocalDateTime.now())) return; // not ended yet

        boolean teacherOpenedQr = s.getQrToken() != null;

        // Students this session was for: prefer the assigned group, else fall
        // back to the module's enrollment list. Without one of these we have
        // no roster, so we just mark finalized and move on.
        List<Integer> roster = resolveRoster(s);
        if (roster.isEmpty()) {
            s.setAttendanceFinalized(true);
            sessionRepo.save(s);
            return;
        }

        // Existing rows (e.g. PRESENT scans) — don't touch, just exclude from
        // the auto-fill below.
        Set<Integer> alreadyMarked = new HashSet<>();
        for (Attendance a : attendanceRepo.findBySessionSessionId(s.getSessionId())) {
            alreadyMarked.add(a.getStudent().getUserId());
        }

        String fillStatus = teacherOpenedQr ? "ABSENT" : "UNMARKED_PRESENT";
        LocalDateTime markedAt = LocalDateTime.now();

        for (Integer studentId : roster) {
            if (alreadyMarked.contains(studentId)) continue;
            Attendance a = new Attendance();
            a.setSession(s);
            a.setStudent(userRepo.getReferenceById(studentId));
            a.setStatus(fillStatus);
            a.setMarkedAt(markedAt);
            attendanceRepo.save(a);
        }

        s.setAttendanceFinalized(true);
        s.setUpdatedAt(LocalDateTime.now());
        sessionRepo.save(s);

        log.info("AttendanceFinalizer: session {} finalized as {} (filled {} of {})",
                s.getSessionId(), fillStatus, roster.size() - alreadyMarked.size(), roster.size());
    }

    /**
     * Get the list of student user-ids that should be considered for this
     * session's attendance.
     *
     *  - If the session targets a specific group, return that group's students.
     *  - Otherwise, fall back to the module's enrollment list.
     *  - If neither yields a list (orphan session), return empty.
     */
    private List<Integer> resolveRoster(ActivitySession s) {
        if (s.getGroup() != null) {
            return studentProfileRepo.findByGroupGroupId(s.getGroup().getGroupId()).stream()
                    .map(p -> p.getUser().getUserId())
                    .toList();
        }
        if (s.getModule() != null) {
            return enrollmentRepo.findByModuleModuleId(s.getModule().getModuleId()).stream()
                    .map(e -> e.getStudent().getUserId())
                    .toList();
        }
        return List.of();
    }
}