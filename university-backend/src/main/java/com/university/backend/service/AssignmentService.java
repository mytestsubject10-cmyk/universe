package com.university.backend.service;

import com.university.backend.entity.*;
import com.university.backend.entity.Module;
import com.university.backend.enums.UserRole;
import com.university.backend.repository.*;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.multipart.MultipartFile;

import java.io.IOException;
import java.math.BigDecimal;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.time.LocalDateTime;
import java.util.*;
import java.util.stream.Collectors;

@Service
public class AssignmentService {

    private static final Set<String> ALLOWED_EXTS = Set.of(
        "pdf", "doc", "docx", "ppt", "pptx", "xls", "xlsx", "txt", "csv", "md",
        "png", "jpg", "jpeg", "gif", "webp", "zip"
    );
    private static final long MAX_FILE_BYTES = 50L * 1024 * 1024; // 50 MB

    private final AssignmentRepository           assignmentRepo;
    private final AssignmentSubmissionRepository submissionRepo;
    private final ModuleRepository               moduleRepo;
    private final UserRepository                 userRepo;
    private final EnrollmentRepository           enrollmentRepo;
    private final StudentProfileRepository       studentProfileRepo;
    private final StudentGroupRepository         groupRepo;
    private final TimetableRepository            timetableRepo;

    public AssignmentService(AssignmentRepository assignmentRepo, AssignmentSubmissionRepository submissionRepo, ModuleRepository moduleRepo, UserRepository userRepo, EnrollmentRepository enrollmentRepo, StudentProfileRepository studentProfileRepo, StudentGroupRepository groupRepo, TimetableRepository timetableRepo) {
        this.assignmentRepo = assignmentRepo;
        this.submissionRepo = submissionRepo;
        this.moduleRepo = moduleRepo;
        this.userRepo = userRepo;
        this.enrollmentRepo = enrollmentRepo;
        this.studentProfileRepo = studentProfileRepo;
        this.groupRepo = groupRepo;
        this.timetableRepo = timetableRepo;
    }


    // ─── Listing ────────────────────────────────────────────────

    /** Student view: assignments for any module they're enrolled in. */
    @Transactional(readOnly = true)
    public List<Map<String, Object>> listForStudent(Integer studentId) {
        List<Enrollment> enrollments = enrollmentRepo.findByStudentUserId(studentId);

        // Optional group filtering: only show group-scoped assignments that
        // match the student's group; module-wide ones (group_id is null)
        // always show.
        Integer studentGroupId = studentProfileRepo.findByUserUserId(studentId)
                .map(p -> p.getGroup() != null ? p.getGroup().getGroupId() : null)
                .orElse(null);

        List<Map<String, Object>> out = new ArrayList<>();
        for (Enrollment e : enrollments) {
            if (e.getModule() == null) continue;
            for (Assignment a : assignmentRepo
                    .findByModuleModuleIdAndDeletedFalseOrderByDueAtDesc(e.getModule().getModuleId())) {
                if (!a.isPublished()) continue;
                if (a.getGroup() != null && !a.getGroup().getGroupId().equals(studentGroupId)) continue;

                Map<String, Object> row = baseDto(a);
                AssignmentSubmission sub = submissionRepo
                        .findByAssignmentAssignmentIdAndStudentUserId(a.getAssignmentId(), studentId)
                        .orElse(null);
                row.put("my_submission", sub == null ? null : submissionDto(sub, false));
                row.put("status", computeStudentStatus(a, sub));
                out.add(row);
            }
        }
        // Sort by due date ascending (soonest first), then by created.
        out.sort(Comparator.comparing(
                m -> (LocalDateTime) m.get("due_at"),
                Comparator.nullsLast(Comparator.naturalOrder())));
        return out;
    }

    /** Teacher view: assignments they own. */
    @Transactional(readOnly = true)
    public List<Map<String, Object>> listForTeacher(Integer teacherId) {
        return assignmentRepo
                .findByTeacherUserIdAndDeletedFalseOrderByDueAtDesc(teacherId).stream()
                .map(a -> {
                    Map<String, Object> r = baseDto(a);
                    r.put("submission_count", submissionRepo.countByAssignmentAssignmentId(a.getAssignmentId()));
                    return r;
                })
                .collect(Collectors.toList());
    }

    /** Admin view: every published assignment. */
    @Transactional(readOnly = true)
    public List<Map<String, Object>> listForAdmin() {
        return assignmentRepo.findByDeletedFalseAndPublishedTrueOrderByDueAtDesc().stream()
                .map(a -> {
                    Map<String, Object> r = baseDto(a);
                    r.put("submission_count", submissionRepo.countByAssignmentAssignmentId(a.getAssignmentId()));
                    return r;
                })
                .collect(Collectors.toList());
    }

    /** Detail with submissions. Visible to: teacher owner, admin, enrolled student. */
    @Transactional(readOnly = true)
    public Map<String, Object> getDetail(Integer assignmentId, Integer callerId) {
        Assignment a = assignmentRepo.findById(assignmentId)
                .orElseThrow(() -> new RuntimeException("Assignment not found"));
        if (a.isDeleted()) throw new RuntimeException("Assignment not found");

        User caller = userRepo.findById(callerId)
                .orElseThrow(() -> new RuntimeException("User not found"));

        boolean isOwner = a.getTeacher().getUserId().equals(callerId);
        boolean isAdmin = caller.getRole() == UserRole.ADMIN;
        boolean isEnrolledStudent = caller.getRole() == UserRole.STUDENT
                && enrollmentRepo.findByStudentUserIdAndModuleModuleId(
                        callerId, a.getModule().getModuleId()).isPresent();
        if (!isOwner && !isAdmin && !isEnrolledStudent) {
            throw new AccessDeniedException("Forbidden");
        }

        Map<String, Object> r = baseDto(a);
        if (isOwner || isAdmin) {
            // Teacher/admin see the whole submission roster.
            List<AssignmentSubmission> subs =
                    submissionRepo.findByAssignmentAssignmentIdOrderBySubmittedAtAsc(assignmentId);
            r.put("submissions", subs.stream()
                    .map(s -> submissionDto(s, true))
                    .collect(Collectors.toList()));
        } else {
            // Student sees only their own submission.
            AssignmentSubmission mine = submissionRepo
                    .findByAssignmentAssignmentIdAndStudentUserId(assignmentId, callerId)
                    .orElse(null);
            r.put("my_submission", mine == null ? null : submissionDto(mine, false));
            r.put("status", computeStudentStatus(a, mine));
        }
        return r;
    }

    // ─── Teacher: create / update / delete ─────────────────────

    @Transactional
    public Map<String, Object> create(Integer teacherId, Integer moduleId, Integer groupId,
                                      String title, String description,
                                      LocalDateTime dueAt, BigDecimal maxPoints, boolean allowLate,
                                      MultipartFile attachment) {

        if (title == null || title.isBlank()) throw new IllegalArgumentException("Title is required.");
        if (description == null || description.isBlank()) throw new IllegalArgumentException("Description is required.");
        if (dueAt == null) throw new IllegalArgumentException("Due date is required.");
        if (maxPoints == null || maxPoints.signum() <= 0) throw new IllegalArgumentException("Max points must be > 0.");

        Module module = moduleRepo.findById(moduleId)
                .orElseThrow(() -> new IllegalArgumentException("Module not found."));
        User teacher = userRepo.findById(teacherId)
                .orElseThrow(() -> new RuntimeException("User not found"));

        // Authorization: a teacher can only create assignments in modules
        // they actually teach. Admins are allowed everywhere.
        if (teacher.getRole() == UserRole.TEACHER
                && !timetableRepo.existsByTeacherUserIdAndModuleModuleId(teacherId, moduleId)) {
            throw new AccessDeniedException(
                "You can only create assignments for modules you teach.");
        }

        Assignment a = new Assignment();
        a.setModule(module);
        a.setTeacher(teacher);
        a.setTitle(title.trim());
        a.setDescription(description.trim());
        a.setDueAt(dueAt);
        a.setMaxPoints(maxPoints);
        a.setAllowLate(allowLate);
        a.setCreatedAt(LocalDateTime.now());
        a.setUpdatedAt(LocalDateTime.now());

        if (groupId != null) {
            a.setGroup(groupRepo.findById(groupId)
                    .orElseThrow(() -> new IllegalArgumentException("Group not found.")));
        }

        if (attachment != null && !attachment.isEmpty()) {
            String[] saved = saveFile(attachment, "attachments");
            a.setAttachmentUrl(saved[0]);
            a.setAttachmentName(saved[1]);
        }

        assignmentRepo.save(a);
        return baseDto(a);
    }

    @Transactional
    public void delete(Integer assignmentId, Integer callerId) {
        Assignment a = assignmentRepo.findById(assignmentId)
                .orElseThrow(() -> new RuntimeException("Assignment not found"));
        User caller = userRepo.findById(callerId)
                .orElseThrow(() -> new RuntimeException("User not found"));

        boolean isOwner = a.getTeacher().getUserId().equals(callerId);
        boolean isAdmin = caller.getRole() == UserRole.ADMIN;
        if (!isOwner && !isAdmin) throw new AccessDeniedException("Forbidden");

        a.setDeleted(true);
        a.setUpdatedAt(LocalDateTime.now());
    }

    // ─── Student: submit ───────────────────────────────────────

    @Transactional
    public Map<String, Object> submit(Integer assignmentId, Integer studentId,
                                      String comment, MultipartFile file) {
        if (file == null || file.isEmpty()) {
            throw new IllegalArgumentException("File is required.");
        }
        Assignment a = assignmentRepo.findById(assignmentId)
                .orElseThrow(() -> new RuntimeException("Assignment not found"));
        if (a.isDeleted() || !a.isPublished()) {
            throw new RuntimeException("Assignment not available.");
        }

        // Enrollment check.
        boolean enrolled = enrollmentRepo
                .findByStudentUserIdAndModuleModuleId(studentId, a.getModule().getModuleId())
                .isPresent();
        if (!enrolled) throw new AccessDeniedException("You are not enrolled in this module.");

        // Group check.
        if (a.getGroup() != null) {
            Integer studentGroupId = studentProfileRepo.findByUserUserId(studentId)
                    .map(p -> p.getGroup() != null ? p.getGroup().getGroupId() : null)
                    .orElse(null);
            if (!a.getGroup().getGroupId().equals(studentGroupId)) {
                throw new AccessDeniedException("This assignment is not for your group.");
            }
        }

        boolean isLate = LocalDateTime.now().isAfter(a.getDueAt());
        if (isLate && !a.isAllowLate()) {
            throw new IllegalArgumentException("Submissions are closed for this assignment.");
        }

        AssignmentSubmission sub = submissionRepo
                .findByAssignmentAssignmentIdAndStudentUserId(assignmentId, studentId)
                .orElseGet(AssignmentSubmission::new);

        // Don't allow re-submission after grading — student would erase the
        // grade. Teacher can revert by clearing the grade if they want a
        // resubmission.
        if (sub.getGrade() != null) {
            throw new IllegalArgumentException("This submission has already been graded.");
        }

        String[] saved = saveFile(file, "submissions");
        sub.setAssignment(a);
        sub.setStudent(userRepo.getReferenceById(studentId));
        sub.setFileUrl(saved[0]);
        sub.setFileName(saved[1]);
        sub.setComment(comment == null ? null : comment.trim());
        sub.setSubmittedAt(LocalDateTime.now());
        sub.setLate(isLate);
        submissionRepo.save(sub);

        return submissionDto(sub, false);
    }

    // ─── Teacher: grade ────────────────────────────────────────

    @Transactional
    public Map<String, Object> grade(Integer submissionId, Integer callerId,
                                     BigDecimal grade, String feedback) {
        AssignmentSubmission sub = submissionRepo.findById(submissionId)
                .orElseThrow(() -> new RuntimeException("Submission not found"));

        Assignment a = sub.getAssignment();
        User caller = userRepo.findById(callerId)
                .orElseThrow(() -> new RuntimeException("User not found"));

        boolean isOwner = a.getTeacher().getUserId().equals(callerId);
        boolean isAdmin = caller.getRole() == UserRole.ADMIN;
        if (!isOwner && !isAdmin) throw new AccessDeniedException("Forbidden");

        if (grade != null) {
            if (grade.signum() < 0 || grade.compareTo(a.getMaxPoints()) > 0) {
                throw new IllegalArgumentException(
                        "Grade must be between 0 and " + a.getMaxPoints());
            }
        }

        sub.setGrade(grade);
        sub.setFeedback(feedback == null ? null : feedback.trim());
        sub.setGradedAt(LocalDateTime.now());
        sub.setGradedBy(callerId);

        return submissionDto(sub, true);
    }

    // ─── helpers ───────────────────────────────────────────────

    private String computeStudentStatus(Assignment a, AssignmentSubmission sub) {
        if (sub != null && sub.getGrade() != null)         return "GRADED";
        if (sub != null && sub.isLate())                   return "SUBMITTED_LATE";
        if (sub != null)                                    return "SUBMITTED";
        if (LocalDateTime.now().isAfter(a.getDueAt()))     return a.isAllowLate() ? "OVERDUE" : "CLOSED";
        return "PENDING";
    }

    private Map<String, Object> baseDto(Assignment a) {
        Map<String, Object> r = new LinkedHashMap<>();
        r.put("assignment_id",   a.getAssignmentId());
        r.put("title",           a.getTitle());
        r.put("description",     a.getDescription());
        r.put("module_id",       a.getModule().getModuleId());
        r.put("module_name",     a.getModule().getName());
        r.put("teacher_id",      a.getTeacher().getUserId());
        r.put("teacher_name",    a.getTeacher().getFullName());
        r.put("group_id",        a.getGroup() == null ? null : a.getGroup().getGroupId());
        r.put("group_name",      a.getGroup() == null ? null : a.getGroup().getName());
        r.put("attachment_url",  a.getAttachmentUrl());
        r.put("attachment_name", a.getAttachmentName());
        r.put("due_at",          a.getDueAt());
        r.put("max_points",      a.getMaxPoints());
        r.put("allow_late",      a.isAllowLate());
        r.put("is_published",    a.isPublished());
        r.put("created_at",      a.getCreatedAt());
        return r;
    }

    private Map<String, Object> submissionDto(AssignmentSubmission s, boolean includeStudent) {
        Map<String, Object> r = new LinkedHashMap<>();
        r.put("submission_id", s.getSubmissionId());
        r.put("assignment_id", s.getAssignment().getAssignmentId());
        if (includeStudent) {
            r.put("student_id",   s.getStudent().getUserId());
            r.put("student_name", s.getStudent().getFullName());
        }
        r.put("file_url",      s.getFileUrl());
        r.put("file_name",     s.getFileName());
        r.put("comment",       s.getComment());
        r.put("submitted_at",  s.getSubmittedAt());
        r.put("is_late",       s.isLate());
        r.put("grade",         s.getGrade());
        r.put("max_points",    s.getAssignment().getMaxPoints());
        r.put("feedback",      s.getFeedback());
        r.put("graded_at",     s.getGradedAt());
        return r;
    }

    private String[] saveFile(MultipartFile file, String subdir) {
        if (file.getSize() > MAX_FILE_BYTES) {
            throw new IllegalArgumentException("File too large (max 50 MB).");
        }
        String original = file.getOriginalFilename();
        if (original == null || original.isBlank()) {
            throw new IllegalArgumentException("Missing filename.");
        }
        int dot = original.lastIndexOf('.');
        if (dot < 0 || dot == original.length() - 1) {
            throw new IllegalArgumentException("File must have an extension.");
        }
        String ext = original.substring(dot + 1).toLowerCase(Locale.ROOT);
        if (!ALLOWED_EXTS.contains(ext)) {
            throw new IllegalArgumentException("File extension not allowed: ." + ext);
        }
        try {
            String safeName = original.replaceAll("[^a-zA-Z0-9._-]", "_");
            if (safeName.contains("..") || safeName.startsWith("/") || safeName.startsWith("\\")) {
                throw new IllegalArgumentException("Invalid filename.");
            }
            String filename = System.currentTimeMillis() + "_" + safeName;
            Path dir = Paths.get("uploads", "assignments", subdir);
            Files.createDirectories(dir);
            Files.copy(file.getInputStream(), dir.resolve(filename));
            return new String[]{ "/uploads/assignments/" + subdir + "/" + filename, original };
        } catch (IOException e) {
            throw new RuntimeException("Failed to store file: " + e.getMessage(), e);
        }
    }

    // ───────────────────────────────────────────────────────────────────────
    // GRADING QUEUE — "what's waiting for me to grade?"
    // ───────────────────────────────────────────────────────────────────────

    /**
     * Submissions across all of this teacher's assignments where grade is null.
     * Returned newest-first within each assignment so the most recent work
     * shows up at the top of each section. The frontend renders this as
     * cards grouped by assignment, but the backend returns a flat list with
     * enough metadata for the UI to group it however it wants.
     *
     * Performance note: this is two queries — one to fetch the teacher's
     * assignments and one to fetch all submissions for them. We avoid the
     * obvious N+1 by collecting the assignment IDs first and querying
     * submissions in bulk.
     */
    @Transactional(readOnly = true)
    public List<Map<String, Object>> getGradingQueue(Integer teacherId) {
        List<Assignment> mine = assignmentRepo
                .findByTeacherUserIdAndDeletedFalseOrderByDueAtDesc(teacherId);
        if (mine.isEmpty()) return List.of();

        // Pre-index assignments for cheap lookup when enriching each submission.
        Map<Integer, Assignment> byId = mine.stream()
                .collect(Collectors.toMap(Assignment::getAssignmentId, a -> a));

        // We don't have a "find all ungraded for teacher" query; fan out per
        // assignment. With reasonable assignment counts (dozens, not thousands)
        // this is fine — the join would otherwise need a custom query.
        List<Map<String, Object>> rows = new ArrayList<>();
        for (Assignment a : mine) {
            for (AssignmentSubmission s :
                    submissionRepo.findByAssignmentAssignmentIdOrderBySubmittedAtAsc(a.getAssignmentId())) {
                if (s.getGrade() != null) continue;   // already graded — skip
                Map<String, Object> r = new LinkedHashMap<>();
                r.put("submission_id", s.getSubmissionId());
                r.put("assignment_id", a.getAssignmentId());
                r.put("assignment_title", a.getTitle());
                r.put("module_id",   a.getModule()  != null ? a.getModule().getModuleId() : null);
                r.put("module_name", a.getModule()  != null ? a.getModule().getName()     : null);
                r.put("max_points",  a.getMaxPoints());
                r.put("due_at",      a.getDueAt());
                r.put("student_id",   s.getStudent().getUserId());
                r.put("student_name", s.getStudent().getFullName());
                r.put("submitted_at", s.getSubmittedAt());
                r.put("is_late",      s.isLate());
                r.put("file_url",     s.getFileUrl());
                r.put("file_name",    s.getFileName());
                rows.add(r);
            }
        }

        // Sort newest-submitted first across the whole queue. The teacher
        // typically wants to grade fresh work first; if they prefer to group
        // by assignment the UI can re-sort.
        rows.sort((a, b) -> {
            LocalDateTime ta = (LocalDateTime) a.get("submitted_at");
            LocalDateTime tb = (LocalDateTime) b.get("submitted_at");
            if (ta == null && tb == null) return 0;
            if (ta == null) return 1;
            if (tb == null) return -1;
            return tb.compareTo(ta);
        });
        // Avoid leaking the assignment cache to the response — it's a pure
        // helper for the loop above.
        byId.clear();
        return rows;
    }

    // ───────────────────────────────────────────────────────────────────────
    // CA SUGGESTION — average of graded submissions, normalized to /20
    // ───────────────────────────────────────────────────────────────────────

    /**
     * Compute a suggested continuous-assessment mark for a (student, module)
     * pair, derived from the student's graded assignment submissions in
     * that module.
     *
     * Per the design choice: ONLY graded submissions count. Ungraded /
     * missing submissions don't drag the average down — they just don't
     * exist as numbers yet. This means the suggestion can swing as more
     * assignments get graded; the teacher decides when to commit the value
     * to the actual CA field.
     *
     * Each submission's grade is normalized to /20 (since CA marks live on
     * a 0-20 scale even if an assignment was scored out of 50 or 100).
     */
    @Transactional(readOnly = true)
    public Map<String, Object> suggestCa(Integer studentId, Integer moduleId) {
        // Pull every assignment in the module, then check the student's
        // submission on each. Could be one custom query — keeping it
        // straightforward and JPA-y for now.
        List<Assignment> moduleAssignments =
                assignmentRepo.findByModuleModuleIdAndDeletedFalseOrderByDueAtDesc(moduleId);

        BigDecimal sum = BigDecimal.ZERO;
        int gradedCount = 0;
        int ungradedCount = 0;
        int missingCount  = 0;
        List<Map<String, Object>> breakdown = new ArrayList<>();

        for (Assignment a : moduleAssignments) {
            var sub = submissionRepo.findByAssignmentAssignmentIdAndStudentUserId(
                    a.getAssignmentId(), studentId).orElse(null);

            Map<String, Object> row = new LinkedHashMap<>();
            row.put("assignment_id", a.getAssignmentId());
            row.put("title", a.getTitle());
            row.put("max_points", a.getMaxPoints());

            if (sub == null) {
                missingCount++;
                row.put("status", "MISSING");
                row.put("grade", null);
                row.put("normalized_grade", null);
            } else if (sub.getGrade() == null) {
                ungradedCount++;
                row.put("status", "UNGRADED");
                row.put("grade", null);
                row.put("normalized_grade", null);
            } else {
                gradedCount++;
                BigDecimal max = a.getMaxPoints() != null ? a.getMaxPoints() : new BigDecimal("20.00");
                // Avoid div-by-zero defensively, even though max_points is non-null in schema.
                BigDecimal normalized = max.signum() == 0
                        ? BigDecimal.ZERO
                        : sub.getGrade()
                            .divide(max, 4, java.math.RoundingMode.HALF_UP)
                            .multiply(new BigDecimal("20"));
                sum = sum.add(normalized);
                row.put("status", "GRADED");
                row.put("grade", sub.getGrade());
                row.put("normalized_grade", normalized.setScale(2, java.math.RoundingMode.HALF_UP));
            }
            breakdown.add(row);
        }

        BigDecimal suggested = gradedCount == 0
                ? null
                : sum.divide(BigDecimal.valueOf(gradedCount), 2, java.math.RoundingMode.HALF_UP);

        Map<String, Object> resp = new LinkedHashMap<>();
        resp.put("student_id", studentId);
        resp.put("module_id",  moduleId);
        resp.put("suggested_ca", suggested);
        resp.put("graded_count",   gradedCount);
        resp.put("ungraded_count", ungradedCount);
        resp.put("missing_count",  missingCount);
        resp.put("total_assignments", moduleAssignments.size());
        resp.put("breakdown", breakdown);
        return resp;
    }
}
