package com.university.backend.service;

import com.university.backend.entity.Grade;
import com.university.backend.entity.GradeSubmissionRequest;
import com.university.backend.entity.GradeSubmissionRequest.Status;
import com.university.backend.entity.Module;
import com.university.backend.entity.User;
import com.university.backend.repository.*;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDateTime;
import java.util.*;
import java.util.stream.Collectors;

/**
 * Business logic for the Grade Submission Request workflow.
 *
 * Admin flow:
 *   1. Admin calls createRequest() for teacher + module + semester.
 *   2. Teacher gets a push notification and sees the request on their dashboard.
 *   3. As the teacher saves final marks, checkAndAutoComplete() is called — when
 *      every enrolled student has a non-null final_mark the request flips to DONE.
 *
 * Teacher dashboard:
 *   - pending_grade_requests  → count of PENDING requests (drives the hero widget)
 *   - grade_submission_requests → list of open requests with deadlines
 */
@Service
public class GradeSubmissionService {

    private final GradeSubmissionRequestRepository requestRepo;
    private final UserRepository userRepo;
    private final ModuleRepository moduleRepo;
    private final EnrollmentRepository enrollmentRepo;
    private final GradeRepository gradeRepo;
    private final NotificationService notificationService;

    public GradeSubmissionService(GradeSubmissionRequestRepository requestRepo,
                                   UserRepository userRepo,
                                   ModuleRepository moduleRepo,
                                   EnrollmentRepository enrollmentRepo,
                                   GradeRepository gradeRepo,
                                   NotificationService notificationService) {
        this.requestRepo = requestRepo;
        this.userRepo = userRepo;
        this.moduleRepo = moduleRepo;
        this.enrollmentRepo = enrollmentRepo;
        this.gradeRepo = gradeRepo;
        this.notificationService = notificationService;
    }

    // ── Admin operations ──────────────────────────────────────────────────────

    /**
     * Admin creates (or re-opens) a grade submission request.
     * If one already exists for this teacher+module+semester it is reused and
     * reset to PENDING (idempotent — safe to call again after a mistake).
     *
     * @param teacherId  target teacher's user_id
     * @param moduleId   module to grade
     * @param semester   1 or 2
     * @param deadline   optional ISO-8601 datetime string; null means no deadline
     * @param adminId    caller's user_id (stored for audit)
     * @return the saved entity as a plain Map (no dedicated DTO needed yet)
     */
    @Transactional
    public Map<String, Object> createRequest(Integer teacherId, Integer moduleId,
                                              Integer semester, LocalDateTime deadline,
                                              Integer adminId) {
        User teacher = userRepo.findById(teacherId)
                .orElseThrow(() -> new RuntimeException("Teacher not found: " + teacherId));
        Module module = moduleRepo.findById(moduleId)
                .orElseThrow(() -> new RuntimeException("Module not found: " + moduleId));
        User admin = userRepo.findById(adminId)
                .orElseThrow(() -> new RuntimeException("Admin not found: " + adminId));

        // Upsert — reuse existing row if present
        GradeSubmissionRequest req = requestRepo
                .findByTeacherUserIdAndModuleModuleIdAndSemester(teacherId, moduleId, semester)
                .orElseGet(GradeSubmissionRequest::new);

        req.setTeacher(teacher);
        req.setModule(module);
        req.setSemester(semester);
        req.setDeadline(deadline);
        req.setStatus(Status.PENDING);
        req.setCreatedBy(admin);
        req.setCompletedAt(null);
        requestRepo.save(req);

        // Notify the teacher
        String deadlineStr = deadline != null
                ? " Deadline: " + deadline.toLocalDate() + "."
                : "";
        notificationService.create(
                teacherId,
                "Grade Submission Required",
                "Please finalise grades for " + module.getName() + " (S" + semester + ")." + deadlineStr,
                "GRADE_REQUEST",
                "/teacher-grades.html?module=" + moduleId + "&sem=" + semester
        );

        return toMap(req);
    }

    /** Admin retrieves all requests across all teachers. */
    public List<Map<String, Object>> getAllRequests() {
        return requestRepo.findAllWithDetails().stream()
                .map(this::toMap)
                .collect(Collectors.toList());
    }

    /** Admin deletes/cancels a request. */
    @Transactional
    public void deleteRequest(Integer requestId) {
        requestRepo.deleteById(requestId);
    }

    // ── Teacher operations ────────────────────────────────────────────────────

    /** Returns all requests assigned to this teacher (PENDING first, then DONE). */
    public List<Map<String, Object>> getRequestsForTeacher(Integer teacherId) {
        return requestRepo.findByTeacherUserIdOrderByCreatedAtDesc(teacherId).stream()
                .map(this::toMap)
                .collect(Collectors.toList());
    }

    /** How many PENDING requests does this teacher have? */
    public long countPendingForTeacher(Integer teacherId) {
        return requestRepo.countPendingForTeacher(teacherId);
    }

    // ── Auto-complete hook (called by GradeService after each save) ───────────

    /**
     * After a grade is saved, check whether the matching submission request
     * (if one exists) is now complete — i.e. every enrolled student in this
     * module+semester has a non-null final_mark.
     *
     * This is called inside GradeService.saveGrade() so completion is detected
     * immediately, with no cron job required.
     */
    @Transactional
    public void checkAndAutoComplete(Integer moduleId, Integer semester) {
        // Find all PENDING requests for this module+semester
        List<GradeSubmissionRequest> pending = requestRepo
                .findAllWithDetails().stream()
                .filter(r -> r.getModule() != null
                        && r.getModule().getModuleId().equals(moduleId)
                        && r.getSemester().equals(semester)
                        && r.getStatus() == Status.PENDING)
                .collect(Collectors.toList());

        if (pending.isEmpty()) return;

        // Count enrolled students vs students with a final mark
        long enrolled = enrollmentRepo.findByModuleModuleId(moduleId).size();
        if (enrolled == 0) return;

        long graded = gradeRepo.findByModuleModuleIdAndDeletedFalse(moduleId).stream()
                .filter((Grade g) -> g.getSemester().equals(semester) && g.getFinalMark() != null)
                .count();

        if (graded < enrolled) return; // still missing marks

        // All done — flip each pending request to DONE
        LocalDateTime now = LocalDateTime.now();
        for (GradeSubmissionRequest req : pending) {
            req.setStatus(Status.DONE);
            req.setCompletedAt(now);
            requestRepo.save(req);

            // Notify the teacher that their submission is recorded as complete
            notificationService.create(
                    req.getTeacher().getUserId(),
                    "Grades Submitted ✓",
                    "All grades for " + req.getModule().getName()
                            + " (S" + semester + ") have been recorded.",
                    "GRADE_DONE",
                    "/teacher-grades.html?module=" + moduleId + "&sem=" + semester
            );
        }
    }

    // ── Mapping helper ────────────────────────────────────────────────────────

    private Map<String, Object> toMap(GradeSubmissionRequest r) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("id", r.getId());
        m.put("teacher_id",   r.getTeacher()  != null ? r.getTeacher().getUserId()   : null);
        m.put("teacher_name", r.getTeacher()  != null ? r.getTeacher().getFullName() : null);
        m.put("module_id",    r.getModule()   != null ? r.getModule().getModuleId()  : null);
        m.put("module_name",  r.getModule()   != null ? r.getModule().getName()      : null);
        m.put("semester",     r.getSemester());
        m.put("deadline",     r.getDeadline() != null ? r.getDeadline().toString()   : null);
        m.put("status",       r.getStatus().name());
        m.put("created_at",   r.getCreatedAt()   != null ? r.getCreatedAt().toString()   : null);
        m.put("completed_at", r.getCompletedAt() != null ? r.getCompletedAt().toString() : null);

        // Live progress counts — lets the admin page render a progress bar
        // without needing a separate API call per request row.
        if (r.getModule() != null) {
            int moduleId  = r.getModule().getModuleId();
            int semester  = r.getSemester();
            long enrolled = enrollmentRepo.findByModuleModuleId(moduleId).size();
            long gradedCount = gradeRepo.findByModuleModuleIdAndDeletedFalse(moduleId).stream()
                    .filter((Grade g) -> g.getSemester().equals(semester) && g.getFinalMark() != null)
                    .count();
            m.put("students_enrolled", enrolled);
            m.put("students_graded",   gradedCount);
        }

        return m;
    }
}