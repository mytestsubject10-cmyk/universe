package com.university.backend.service;

import com.university.backend.entity.ActivitySession;
import com.university.backend.entity.Attendance;
import com.university.backend.entity.Enrollment;
import com.university.backend.entity.Module;
import com.university.backend.entity.Timetable;
import com.university.backend.entity.User;
import com.university.backend.enums.SessionType;
import com.university.backend.enums.UserRole;
import com.university.backend.exception.QrCodeExpiredException;
import com.university.backend.exception.QrCodeInvalidException;
import com.university.backend.repository.ActivitySessionRepository;
import com.university.backend.repository.AttendanceRepository;
import com.university.backend.repository.EnrollmentRepository;
import com.university.backend.repository.StudentProfileRepository;
import com.university.backend.repository.TimetableRepository;
import com.university.backend.repository.UserRepository;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.LocalTime;
import java.util.*;
import java.util.stream.Collectors;

@Service
public class AttendanceService {

    /**
     * A module is flagged WARNING for the student once they have THIS MANY
     * absences in it. Threshold is per-module, count-based — not a percentage.
     */
    public static final int ABSENCE_LIMIT = 3;

    private final AttendanceRepository      attendanceRepo;
    private final ActivitySessionRepository sessionRepo;
    private final TimetableRepository       timetableRepo;
    private final UserRepository            userRepo;
    private final EnrollmentRepository      enrollmentRepo;
    private final StudentProfileRepository  studentProfileRepo;

    public AttendanceService(AttendanceRepository attendanceRepo, ActivitySessionRepository sessionRepo, TimetableRepository timetableRepo, UserRepository userRepo, EnrollmentRepository enrollmentRepo, StudentProfileRepository studentProfileRepo) {
        this.attendanceRepo = attendanceRepo;
        this.sessionRepo = sessionRepo;
        this.timetableRepo = timetableRepo;
        this.userRepo = userRepo;
        this.enrollmentRepo = enrollmentRepo;
        this.studentProfileRepo = studentProfileRepo;
    }


    // ─── QR generation ─────────────────────────────────────────

    /**
     * How long a QR token stays valid after the teacher rotates it.
     *
     * The teacher page rotates the QR on a 10-second timer. A small grace
     * window beyond that (so the legacy/previous token still validates a
     * scan that started a fraction of a second before the rotation) lets
     * the system stay usable in the room without giving a friend who was
     * sent a photo of the screen any meaningful head-start.
     *
     * Lifetime used to be 15 minutes — which made photo-sharing trivial.
     */
    private static final int QR_LIFETIME_SECONDS = 15;

    @Transactional
    public ActivitySession generateQrToken(Integer slotId) {
        Timetable slot = timetableRepo.findById(slotId)
                .orElseThrow(() -> new RuntimeException(
                        "No timetable slot or activity session found with id " + slotId));

        LocalDate today = LocalDate.now();
        LocalTime slotStart = slot.getStartTime() != null ? slot.getStartTime() : LocalTime.MIDNIGHT;
        LocalTime slotEnd   = slot.getEndTime()   != null ? slot.getEndTime()   : slotStart.plusHours(2);

        LocalDateTime dayStart = today.atStartOfDay();
        LocalDateTime dayEnd   = today.plusDays(1).atStartOfDay();

        ActivitySession session = sessionRepo
                .findFirstByTimetableSlotIdAndStartTimeGreaterThanEqualAndStartTimeLessThan(
                        slotId, dayStart, dayEnd)
                .orElseGet(() -> {
                    ActivitySession s = new ActivitySession();
                    s.setModule(slot.getModule());
                    s.setTeacher(slot.getTeacher());
                    s.setRoom(slot.getRoom());
                    s.setGroup(slot.getGroup());
                    s.setStartTime(LocalDateTime.of(today, slotStart));
                    s.setEndTime(LocalDateTime.of(today, slotEnd));
                    s.setSessionType(slot.getSessionType() != null
                            ? slot.getSessionType()
                            : SessionType.LECTURE);
                    s.setTimetableSlotId(slotId);
                    s.setUpdatedAt(LocalDateTime.now());
                    return s;
                });

        session.setQrToken(UUID.randomUUID().toString());
        session.setQrExpiry(LocalDateTime.now().plusSeconds(QR_LIFETIME_SECONDS));
        session.setUpdatedAt(LocalDateTime.now());
        return sessionRepo.save(session);
    }

    // ─── Student scanning ──────────────────────────────────────

    @Transactional
    public Attendance markAttendanceByQr(String qrToken, Integer studentId) {
        ActivitySession session = sessionRepo.findByQrToken(qrToken)
                .orElseThrow(() -> new QrCodeInvalidException(
                        "This QR code isn't recognised. Double-check the token and try again."));

        // qrExpiry == null means: token row exists but the teacher never finalised
        // a window. Treat that as "expired with unknown expiry" — same UX outcome
        // as a stale token (refresh required), but with a friendlier wording handled
        // by the global handler when expiredAt is null.
        if (session.getQrExpiry() == null
                || session.getQrExpiry().isBefore(LocalDateTime.now())) {
            throw new QrCodeExpiredException(session.getQrExpiry());
        }

        if (session.getModule() != null) {
            boolean enrolled = enrollmentRepo
                    .findByStudentUserIdAndModuleModuleId(studentId, session.getModule().getModuleId())
                    .isPresent();
            if (!enrolled) {
                throw new AccessDeniedException("You are not enrolled in this module.");
            }
        }

        if (session.getGroup() != null) {
            Integer sessionGroupId = session.getGroup().getGroupId();
            Integer studentGroupId = studentProfileRepo.findByUserUserId(studentId)
                    .map(p -> p.getGroup() != null ? p.getGroup().getGroupId() : null)
                    .orElse(null);
            if (!sessionGroupId.equals(studentGroupId)) {
                throw new AccessDeniedException("This session is not for your group.");
            }
        }

        Attendance att = attendanceRepo
                .findBySessionSessionIdAndStudentUserId(session.getSessionId(), studentId)
                .orElse(new Attendance());

        // A scan ALWAYS wins. If we previously marked the student ABSENT
        // (e.g. finalizer ran or a teacher logged it manually), the scan
        // overrides — that's the "presence cancels absence" rule.
        att.setSession(session);
        att.setStudent(userRepo.getReferenceById(studentId));
        att.setStatus("PRESENT");
        att.setMarkedAt(LocalDateTime.now());
        att.setMarkedBy(studentId);

        return attendanceRepo.save(att);
    }

    // ─── Listings ──────────────────────────────────────────────

    public List<Attendance> getSessionAttendance(Integer sessionId) {
        return attendanceRepo.findBySessionSessionId(sessionId);
    }

    public List<Attendance> getStudentAttendance(Integer studentId) {
        return attendanceRepo.findByStudentUserId(studentId);
    }

    /**
     * Returns all students enrolled in this session's module/group who do NOT
     * currently have a PRESENT attendance row — i.e. they didn't scan the QR.
     * Used by the "Mark Manually" modal so the teacher can selectively
     * promote late/cross-group students to PRESENT.
     */
    @Transactional(readOnly = true)
    public List<Map<String, Object>> getNotPresentStudents(Integer sessionId) {
        ActivitySession session = sessionRepo.findById(sessionId)
                .orElseThrow(() -> new RuntimeException("Session not found: " + sessionId));

        // Collect IDs already marked PRESENT for this session.
        Set<Integer> presentIds = attendanceRepo.findBySessionSessionId(sessionId).stream()
                .filter(a -> "PRESENT".equals(a.getStatus()))
                .map(a -> a.getStudent().getUserId())
                .collect(java.util.stream.Collectors.toSet());

        // Resolve the roster (same logic as AttendanceFinalizer).
        List<com.university.backend.entity.User> roster;
        if (session.getGroup() != null) {
            roster = studentProfileRepo.findByGroupGroupId(session.getGroup().getGroupId())
                    .stream().map(p -> p.getUser()).toList();
        } else if (session.getModule() != null) {
            roster = enrollmentRepo.findByModuleModuleId(session.getModule().getModuleId())
                    .stream().map(e -> e.getStudent()).toList();
        } else {
            return List.of();
        }

        return roster.stream()
                .filter(u -> !presentIds.contains(u.getUserId()))
                .map(u -> {
                    Map<String, Object> m = new java.util.LinkedHashMap<>();
                    m.put("student_id", u.getUserId());
                    m.put("full_name",  u.getFullName());
                    m.put("username",   u.getUsername());
                    // Include student_id_number and group_name for the manual-mark modal.
                    studentProfileRepo.findByUserUserId(u.getUserId()).ifPresent(sp -> {
                        m.put("student_id_number", sp.getStudentIdNumber());
                        m.put("group_name", sp.getGroup() != null
                                ? String.valueOf(sp.getGroup().getGroupNumber()) : "");
                    });
                    // Current status: ABSENT row or no row yet
                    attendanceRepo.findBySessionSessionIdAndStudentUserId(sessionId, u.getUserId())
                            .ifPresentOrElse(
                                    a -> m.put("status", a.getStatus()),
                                    () -> m.put("status", "NOT_RECORDED"));
                    return m;
                })
                .toList();
    }

    /**
     * Bulk-mark from the teacher's "running session" view.
     *
     * Important: a student already marked PRESENT (e.g. they scanned, or a
     * teacher recovered a past absence) is NEVER flipped to ABSENT here.
     * Only students whose current state is missing OR was previously ABSENT
     * can be set ABSENT — and only when they are explicitly NOT in
     * presentIds.
     *
     * Conversely, putting a student in presentIds always sets them PRESENT,
     * overriding any prior ABSENT.
     */
    @Transactional
    public int markBulkAttendance(Integer sessionId, List<Integer> studentIds,
                                  List<Integer> presentIds, Integer markedByUserId) {
        ActivitySession session = sessionRepo.findById(sessionId)
                .orElseThrow(() -> new RuntimeException("Session not found: " + sessionId));

        Set<Integer> present = new HashSet<>(presentIds);
        int count = 0;
        for (Integer studentId : studentIds) {
            Attendance att = attendanceRepo
                    .findBySessionSessionIdAndStudentUserId(sessionId, studentId)
                    .orElse(null);

            boolean wantPresent = present.contains(studentId);

            if (att == null) {
                att = new Attendance();
                att.setSession(session);
                att.setStudent(userRepo.getReferenceById(studentId));
            } else if (!wantPresent && "PRESENT".equals(att.getStatus())) {
                // Refuse to silently demote an established PRESENT to ABSENT.
                continue;
            }

            att.setStatus(wantPresent ? "PRESENT" : "ABSENT");
            att.setMarkedAt(LocalDateTime.now());
            att.setMarkedBy(markedByUserId);
            attendanceRepo.save(att);
            count++;
        }
        return count;
    }

    /**
     * Recovery / late mark by a teacher or admin.
     *
     * Use cases:
     *   - student arrived late / recovered the session in another group
     *   - student was wrongly marked absent
     *
     * Behavior: forces the (session, student) row to PRESENT regardless of
     * prior state. This is the canonical "presence cancels absence" path.
     */
    @Transactional
    public Attendance recoverPresence(Integer sessionId, Integer studentId, Integer markedByUserId) {
        ActivitySession session = sessionRepo.findById(sessionId)
                .orElseThrow(() -> new RuntimeException("Session not found: " + sessionId));

        Attendance att = attendanceRepo
                .findBySessionSessionIdAndStudentUserId(sessionId, studentId)
                .orElse(new Attendance());

        att.setSession(session);
        att.setStudent(userRepo.getReferenceById(studentId));
        att.setStatus("PRESENT");
        att.setMarkedAt(LocalDateTime.now());
        att.setMarkedBy(markedByUserId);
        return attendanceRepo.save(att);
    }

    /**
     * Authorization helper for the recovery endpoint: only the teaching
     * teacher of the session, or any admin, can flip an absence.
     */
    public void assertCanEditAttendance(Integer sessionId, Integer callerId) {
        ActivitySession session = sessionRepo.findById(sessionId)
                .orElseThrow(() -> new RuntimeException("Session not found: " + sessionId));
        User caller = userRepo.findById(callerId)
                .orElseThrow(() -> new RuntimeException("User not found"));
        if (caller.getRole() == UserRole.ADMIN) return;
        if (caller.getRole() == UserRole.TEACHER
                && session.getTeacher() != null
                && session.getTeacher().getUserId().equals(callerId)) return;
        throw new AccessDeniedException("Only the session teacher or an admin can edit attendance.");
    }

    /**
     * Same idea as assertCanEditAttendance, but the incoming id may refer to
     * either an existing ActivitySession OR a Timetable slot (because
     * generateQrToken creates a session on demand from a slot). We first try
     * the session table, and fall back to checking the slot's teacher binding.
     *
     * Admins always pass. Teachers must own the session/slot. Any other role
     * is rejected.
     */
    public void assertCanEditSessionOrSlot(Integer id, Integer callerId) {
        User caller = userRepo.findById(callerId)
                .orElseThrow(() -> new RuntimeException("User not found"));
        if (caller.getRole() == UserRole.ADMIN) return;
        if (caller.getRole() != UserRole.TEACHER) {
            throw new AccessDeniedException(
                "Only the session teacher or an admin can do this.");
        }
        // Existing session?
        Optional<ActivitySession> session = sessionRepo.findById(id);
        if (session.isPresent()) {
            if (session.get().getTeacher() != null
                    && session.get().getTeacher().getUserId().equals(callerId)) return;
            throw new AccessDeniedException(
                "Only the session teacher or an admin can do this.");
        }
        // Otherwise must be a timetable slot. The slot's teacher is the truth.
        Timetable slot = timetableRepo.findById(id)
                .orElseThrow(() -> new RuntimeException(
                    "No timetable slot or activity session found with id " + id));
        if (slot.getTeacher() != null && slot.getTeacher().getUserId().equals(callerId)) return;
        throw new AccessDeniedException(
            "Only the session teacher or an admin can do this.");
    }

    // ─── Student-facing summary ────────────────────────────────

    /**
     * Per-module attendance summary for the student dashboard.
     *
     * Status threshold is COUNT-BASED:
     *   absent < ABSENCE_LIMIT  -> OK
     *   absent >= ABSENCE_LIMIT -> WARNING
     *
     * UNMARKED_PRESENT does NOT count toward absences (the student showed up;
     * teacher just didn't run QR — that's an admin concern, not the student's).
     */
    @Transactional(readOnly = true)
    public List<Map<String, Object>> getStudentSummary(Integer studentId) {
        List<Attendance> all = attendanceRepo.findByStudentUserId(studentId);

        Map<Integer, List<Attendance>> byModule = new LinkedHashMap<>();
        Map<Integer, String>  moduleNames = new HashMap<>();
        Map<Integer, String>  moduleCodes = new HashMap<>();

        for (Attendance a : all) {
            if (a.getSession() == null || a.getSession().getModule() == null) continue;
            Module m = a.getSession().getModule();
            byModule.computeIfAbsent(m.getModuleId(), k -> new ArrayList<>()).add(a);
            moduleNames.putIfAbsent(m.getModuleId(), m.getName());
            moduleCodes.putIfAbsent(m.getModuleId(), m.getCode());
        }

        // Include enrolled-but-no-records modules so they aren't invisible.
        for (Enrollment e : enrollmentRepo.findByStudentUserId(studentId)) {
            if (e.getModule() == null) continue;
            byModule.computeIfAbsent(e.getModule().getModuleId(), k -> new ArrayList<>());
            moduleNames.putIfAbsent(e.getModule().getModuleId(), e.getModule().getName());
            moduleCodes.putIfAbsent(e.getModule().getModuleId(), e.getModule().getCode());
        }

        List<Map<String, Object>> out = new ArrayList<>();
        for (Map.Entry<Integer, List<Attendance>> e : byModule.entrySet()) {
            List<Attendance> rows = e.getValue();
            long present  = rows.stream().filter(a -> "PRESENT".equals(a.getStatus())).count();
            long unmarked = rows.stream().filter(a -> "UNMARKED_PRESENT".equals(a.getStatus())).count();
            long absent   = rows.stream().filter(a -> "ABSENT".equals(a.getStatus())).count();
            long late     = rows.stream().filter(a -> "LATE".equals(a.getStatus())).count();
            long excused  = rows.stream().filter(a -> "EXCUSED".equals(a.getStatus())).count();

            String status = absent >= ABSENCE_LIMIT ? "WARNING" : "OK";

            // Per-session detail for the "My Absent Sessions" widget on the
            // student attendance page. Sorted newest-first.
            List<Map<String, Object>> sessions = rows.stream()
                    .filter(a -> a.getSession() != null)
                    .sorted(Comparator.comparing(
                            (Attendance a) -> a.getSession().getStartTime() == null
                                    ? LocalDateTime.MIN
                                    : a.getSession().getStartTime())
                            .reversed())
                    .map(a -> {
                        Map<String, Object> s = new LinkedHashMap<>();
                        s.put("attendance_id", a.getAttendanceId());
                        s.put("session_id",    a.getSession().getSessionId());
                        s.put("start_time",    a.getSession().getStartTime());
                        s.put("end_time",      a.getSession().getEndTime());
                        s.put("session_type",  a.getSession().getSessionType() != null
                                ? a.getSession().getSessionType().name() : null);
                        s.put("status",        a.getStatus());
                        s.put("justified",     a.isJustified());
                        s.put("module_name",   moduleNames.getOrDefault(e.getKey(), null));
                        return s;
                    })
                    .collect(Collectors.toList());

            Map<String, Object> r = new LinkedHashMap<>();
            r.put("module_id",        e.getKey());
            r.put("module_name",      moduleNames.getOrDefault(e.getKey(), "Module " + e.getKey()));
            r.put("module_code",      moduleCodes.get(e.getKey()));
            r.put("total_sessions",   rows.size());
            r.put("present",          present);
            r.put("unmarked_present", unmarked);
            r.put("absent",           absent);
            r.put("late",             late);
            r.put("excused",          excused);
            r.put("absence_limit",    ABSENCE_LIMIT);
            r.put("absences_left",    Math.max(0, ABSENCE_LIMIT - absent));
            r.put("status",           status);
            r.put("sessions",         sessions);
            out.add(r);
        }
        return out;
    }

    // ─── Admin log ─────────────────────────────────────────────

    @Transactional(readOnly = true)
    public List<Map<String, Object>> getAdminLog(LocalDate from, LocalDate to,
                                                 String status, Integer moduleId, Integer groupId) {
        LocalDateTime fromTs = (from != null ? from : LocalDate.now().minusDays(30)).atStartOfDay();
        LocalDateTime toTs   = (to   != null ? to   : LocalDate.now()).plusDays(1).atStartOfDay();

        List<Attendance> rows = attendanceRepo
                .findBySessionEndTimeBetweenOrderBySessionEndTimeDesc(fromTs, toTs);

        List<Attendance> filtered = rows.stream()
                .filter(a -> a.getSession() != null)
                .filter(a -> status   == null || status.isBlank()
                        || status.equalsIgnoreCase(a.getStatus()))
                .filter(a -> moduleId == null
                        || (a.getSession().getModule() != null
                            && moduleId.equals(a.getSession().getModule().getModuleId())))
                .filter(a -> groupId == null
                        || (a.getSession().getGroup() != null
                            && groupId.equals(a.getSession().getGroup().getGroupId())))
                .collect(Collectors.toList());

        // Pre-fetch every distinct student's profile in one go so we don't
        // hit the DB once per attendance row when resolving the delegate flag
        // and the group fallback. The map can stay small even for large logs
        // because the same students recur many times.
        Set<Integer> studentIds = filtered.stream()
                .map(a -> a.getStudent() != null ? a.getStudent().getUserId() : null)
                .filter(Objects::nonNull)
                .collect(Collectors.toSet());
        Map<Integer, com.university.backend.entity.StudentProfile> profilesByUserId =
                new HashMap<>();
        for (Integer sid : studentIds) {
            studentProfileRepo.findByUserUserId(sid)
                    .ifPresent(sp -> profilesByUserId.put(sid, sp));
        }

        return filtered.stream()
                .map(a -> toLogRow(a, profilesByUserId))
                .collect(Collectors.toList());
    }

    private Map<String, Object> toLogRow(
            Attendance a,
            Map<Integer, com.university.backend.entity.StudentProfile> profilesByUserId
    ) {
        ActivitySession s = a.getSession();
        Map<String, Object> r = new LinkedHashMap<>();
        r.put("attendance_id", a.getAttendanceId());
        r.put("session_id",    s.getSessionId());
        r.put("session_start", s.getStartTime());
        r.put("session_end",   s.getEndTime());
        r.put("session_type",  s.getSessionType() != null ? s.getSessionType().name() : null);
        r.put("module_id",     s.getModule() != null ? s.getModule().getModuleId() : null);
        r.put("module_name",   s.getModule() != null ? s.getModule().getName() : null);

        // Group resolution:
        //   1. If the session was scheduled for a specific group, use that
        //      (this is the most precise — TD / TP sessions usually have one).
        //   2. Otherwise fall back to the *student's* enrolled group, so
        //      section-wide CM lectures still show which group the row belongs to.
        //   `session_group_present` lets the UI distinguish the two cases.
        boolean sessionHasGroup = s.getGroup() != null;
        Integer groupId   = sessionHasGroup ? s.getGroup().getGroupId() : null;
        String  groupName = sessionHasGroup ? s.getGroup().getName()    : null;
        boolean isDelegate = false;
        if (a.getStudent() != null) {
            var sp = profilesByUserId.get(a.getStudent().getUserId());
            if (sp != null) {
                isDelegate = sp.isDelegate();
                if (groupId == null && sp.getGroup() != null) {
                    groupId   = sp.getGroup().getGroupId();
                    groupName = sp.getGroup().getName();
                }
            }
        }
        r.put("group_id",              groupId);
        r.put("group_name",            groupName);
        r.put("session_group_present", sessionHasGroup);

        r.put("teacher_id",    s.getTeacher() != null ? s.getTeacher().getUserId()   : null);
        r.put("teacher_name",  s.getTeacher() != null ? s.getTeacher().getFullName() : null);
        r.put("student_id",    a.getStudent() != null ? a.getStudent().getUserId()   : null);
        r.put("student_name",  a.getStudent() != null ? a.getStudent().getFullName() : null);
        r.put("is_delegate",   isDelegate);
        r.put("status",        a.getStatus());
        r.put("marked_at",     a.getMarkedAt());
        r.put("qr_was_used",   s.getQrToken() != null);
        return r;
    }
}