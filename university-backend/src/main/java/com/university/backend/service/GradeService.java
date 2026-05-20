package com.university.backend.service;

import com.university.backend.dto.request.GradeRequest;
import com.university.backend.dto.response.GradeResponse;
import com.university.backend.entity.Grade;
import com.university.backend.entity.GradeHistory;
import com.university.backend.entity.User;
import com.university.backend.enums.UserRole;
import com.university.backend.repository.AcademicYearRepository;
import com.university.backend.repository.AttendanceRepository;
import com.university.backend.repository.GradeHistoryRepository;
import com.university.backend.repository.GradeRepository;
import com.university.backend.repository.ModuleRepository;
import com.university.backend.repository.StudentProfileRepository;
import com.university.backend.repository.TimetableRepository;
import com.university.backend.repository.UserRepository;
import org.springframework.data.domain.PageRequest;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.Month;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;

@Service
public class GradeService {

    private final GradeRepository gradeRepo;
    private final UserRepository userRepo;
    private final ModuleRepository moduleRepo;
    private final AcademicYearRepository academicYearRepo;
    private final GradeHistoryRepository historyRepo;
    private final TimetableRepository timetableRepo;
    private final NotificationService notificationService;
    private final AttendanceRepository attendanceRepo;
    private final StudentProfileRepository studentProfileRepo;
    private final GradeSubmissionService gradeSubmissionService;

    public GradeService(GradeRepository gradeRepo, UserRepository userRepo, ModuleRepository moduleRepo,
                        AcademicYearRepository academicYearRepo, GradeHistoryRepository historyRepo,
                        TimetableRepository timetableRepo, NotificationService notificationService,
                        AttendanceRepository attendanceRepo,
                        StudentProfileRepository studentProfileRepo,
                        GradeSubmissionService gradeSubmissionService) {
        this.gradeRepo = gradeRepo;
        this.userRepo = userRepo;
        this.moduleRepo = moduleRepo;
        this.academicYearRepo = academicYearRepo;
        this.historyRepo = historyRepo;
        this.timetableRepo = timetableRepo;
        this.notificationService = notificationService;
        this.attendanceRepo = attendanceRepo;
        this.studentProfileRepo = studentProfileRepo;
        this.gradeSubmissionService = gradeSubmissionService;
    }


    /**
     * Authorization helper: throws AccessDeniedException if the editor is a
     * teacher who doesn't teach this module. Admins (and unknown editors —
     * e.g. internal/system calls with editorUserId==null) pass through.
     *
     * The "teaches" relation is defined as: at least one timetable slot pairs
     * this teacher with this module. Same definition the rest of the
     * codebase uses (see AdminService.getTeachingLoad).
     */
    private void requireModuleAccess(Integer editorUserId, Integer moduleId) {
        if (editorUserId == null || moduleId == null) return;
        User editor = userRepo.findById(editorUserId).orElse(null);
        if (editor == null) return;
        if (editor.getRole() == UserRole.ADMIN) return;
        if (editor.getRole() == UserRole.TEACHER) {
            if (!timetableRepo.existsByTeacherUserIdAndModuleModuleId(editorUserId, moduleId)) {
                throw new AccessDeniedException(
                    "You can only grade students in modules you teach.");
            }
            return;
        }
        // Anything that isn't TEACHER or ADMIN has no business in here.
        throw new AccessDeniedException("Not allowed to modify grades.");
    }

    // ───────────────────────────────────────────────────────────────────────
    // CREATE / UPDATE
    // ───────────────────────────────────────────────────────────────────────

    /** Backward-compat overload — used by callers that don't know the editor. */
    @Transactional
    public GradeResponse saveGrade(GradeRequest req) {
        return saveGrade(req, /*editorUserId=*/ null, /*reason=*/ null);
    }

    /**
     * Save (create or update) a grade. The editor is the staff user
     * performing the operation — used for the audit trail. Reason is free
     * text and may be null.
     *
     * Behavior matrix (driven by whether a row already exists for the
     * student/module/year/semester key):
     *   - No row at all          → create.
     *   - Row exists, deleted    → restore + apply new values (logs RESTORED).
     *   - Row exists, not deleted → update existing values.
     *
     * History is recorded only when the *computed final mark* changes, so
     * fixing a typo in the midterm without affecting the final mark won't
     * spam the audit log.
     */
    @Transactional
    public GradeResponse saveGrade(GradeRequest req, Integer editorUserId, String reason) {
        // Authorization: a teacher may only grade students in modules they
        // actually teach. Admins are allowed everywhere.
        requireModuleAccess(editorUserId, req.getModuleId());

        // Auto-resolve yearId to latest academic year if not provided
        Integer yearId = req.getYearId();
        if (yearId == null) {
            yearId = academicYearRepo.findTopByOrderByYearIdDesc()
                    .orElseThrow(() -> new RuntimeException("No academic year found"))
                    .getYearId();
        }
        final Integer resolvedYearId = yearId;

        Grade existing = gradeRepo
                .findByStudentUserIdAndModuleModuleIdAndYearYearIdAndSemester(
                        req.getStudentId(), req.getModuleId(), resolvedYearId, req.getSemester())
                .orElse(null);

        final boolean isNewGrade = (existing == null);
        final boolean wasDeleted = existing != null && existing.isDeleted();
        Grade grade = isNewGrade ? new Grade() : existing;

        // Capture pre-state for history.
        BigDecimal oldFinalMark = isNewGrade ? null : existing.getFinalMark();

        grade.setStudent(userRepo.getReferenceById(req.getStudentId()));
        grade.setModule(moduleRepo.getReferenceById(req.getModuleId()));
        grade.setYear(academicYearRepo.getReferenceById(resolvedYearId));
        grade.setSemester(req.getSemester());
        grade.setMidtermMark(req.getMidtermMark());
        grade.setContinuousAssessmentMark(req.getContinuousAssessmentMark());
        grade.setFinalExamMark(req.getFinalExamMark());
        grade.setOralResit(req.getOralResit());
        grade.setWrittenResit(req.getWrittenResit());
        grade.setDeleted(false);              // restore in case it was soft-deleted
        grade.setUpdatedAt(LocalDateTime.now());

        Grade saved = gradeRepo.save(grade);
        // Reload so the computed final_mark column is populated for history + DTO.
        Grade reloaded = gradeRepo.findById(saved.getGradeId()).orElse(saved);
        BigDecimal newFinalMark = reloaded.getFinalMark();

        // Audit row: only when the computed final mark actually changes
        // (or on create / restore, which are inherently meaningful events).
        boolean markChanged = !markEquals(oldFinalMark, newFinalMark);
        if (isNewGrade || wasDeleted || markChanged) {
            String tag = isNewGrade ? "[CREATED]" : (wasDeleted ? "[RESTORED]" : null);
            String fullReason = composeReason(tag, reason);
            recordHistory(reloaded, editorUserId, oldFinalMark, newFinalMark, fullReason);
        }

        // Notify the student. We notify on creation, on restore, and on
        // any final-mark change. Edits that don't move the final mark stay
        // silent — same logic as the audit log above.
        boolean shouldNotify = isNewGrade || wasDeleted || markChanged;
        if (shouldNotify) {
            try {
                String moduleName = reloaded.getModule() != null ? reloaded.getModule().getName() : "a module";
                String title = isNewGrade ? "New grade posted" : "Your grade was updated";
                String body = newFinalMark != null
                    ? "Your grade for " + moduleName + " is now " + newFinalMark + "."
                    : "Your grade for " + moduleName + " has been updated.";
                notificationService.create(
                    req.getStudentId(),
                    title, body,
                    isNewGrade ? "GRADE_POSTED" : "GRADE_UPDATED",
                    "/grades-overview.html?module_id=" + req.getModuleId()
                );
            } catch (Exception ignored) { /* best-effort */ }
        }

        // Check if this grade save completes a pending submission request
        triggerSubmissionCheck(req.getModuleId(), req.getSemester());

        return toResponse(reloaded);
    }

    // After saving, check if this completes a pending submission request
    // (runs in its own try-catch so a failure here never rolls back the grade save)
    private void triggerSubmissionCheck(Integer moduleId, Integer semester) {
        try { gradeSubmissionService.checkAndAutoComplete(moduleId, semester); }
        catch (Exception ignored) { /* best-effort — never fail a grade save */ }
    }

    /**
     * Soft-delete a grade. Teachers and admins are allowed (matching the
     * permission model on edit). The row stays in the database with
     * is_deleted=true; an audit row records the change. Students stop
     * seeing the grade immediately.
     */
    @Transactional
    public void deleteGrade(Integer gradeId, Integer editorUserId, String reason) {
        Grade g = gradeRepo.findById(gradeId)
                .orElseThrow(() -> new RuntimeException("Grade not found"));
        if (g.isDeleted()) return;   // idempotent — deleting twice is a no-op

        User editor = userRepo.findById(editorUserId)
                .orElseThrow(() -> new RuntimeException("User not found"));
        if (editor.getRole() != UserRole.TEACHER && editor.getRole() != UserRole.ADMIN) {
            throw new SecurityException("Only teachers and admins can delete grades.");
        }
        // Module-ownership check: a teacher may only delete grades in modules
        // they teach. Admins pass through.
        Integer moduleId = g.getModule() != null ? g.getModule().getModuleId() : null;
        requireModuleAccess(editorUserId, moduleId);

        BigDecimal oldFinalMark = g.getFinalMark();
        g.setDeleted(true);
        g.setUpdatedAt(LocalDateTime.now());
        gradeRepo.save(g);

        recordHistory(g, editorUserId, oldFinalMark, /*newFinalMark=*/ null,
                composeReason("[DELETED]", reason));

        // Notify the student that their grade was removed. Different type
        // ("GRADE_DELETED") so the UI can style it differently if needed.
        try {
            String moduleName = g.getModule() != null ? g.getModule().getName() : "a module";
            notificationService.create(
                g.getStudent().getUserId(),
                "A grade was removed",
                "Your grade for " + moduleName + " has been removed.",
                "GRADE_DELETED",
                "/grades-overview.html"
            );
        } catch (Exception ignored) { /* best-effort */ }
    }

    /**
     * Restore a previously soft-deleted grade. Same permission rule as
     * delete. Useful when a teacher slips and immediately wants to undo.
     */
    @Transactional
    public GradeResponse restoreGrade(Integer gradeId, Integer editorUserId, String reason) {
        Grade g = gradeRepo.findById(gradeId)
                .orElseThrow(() -> new RuntimeException("Grade not found"));
        if (!g.isDeleted()) return toResponse(g);   // already live

        User editor = userRepo.findById(editorUserId)
                .orElseThrow(() -> new RuntimeException("User not found"));
        if (editor.getRole() != UserRole.TEACHER && editor.getRole() != UserRole.ADMIN) {
            throw new SecurityException("Only teachers and admins can restore grades.");
        }
        Integer moduleId = g.getModule() != null ? g.getModule().getModuleId() : null;
        requireModuleAccess(editorUserId, moduleId);

        g.setDeleted(false);
        g.setUpdatedAt(LocalDateTime.now());
        Grade saved = gradeRepo.save(g);
        Grade reloaded = gradeRepo.findById(saved.getGradeId()).orElse(saved);

        recordHistory(reloaded, editorUserId, /*oldFinalMark=*/ null, reloaded.getFinalMark(),
                composeReason("[RESTORED]", reason));

        try {
            String moduleName = reloaded.getModule() != null ? reloaded.getModule().getName() : "a module";
            notificationService.create(
                reloaded.getStudent().getUserId(),
                "Your grade was restored",
                reloaded.getFinalMark() != null
                    ? "Your grade for " + moduleName + " is " + reloaded.getFinalMark() + "."
                    : "Your grade for " + moduleName + " is back.",
                "GRADE_UPDATED",
                "/grades-overview.html"
            );
        } catch (Exception ignored) { /* best-effort */ }

        return toResponse(reloaded);
    }

    // ───────────────────────────────────────────────────────────────────────
    // READ
    // ───────────────────────────────────────────────────────────────────────

    @Transactional(readOnly = true)
    public List<GradeResponse> getStudentGrades(Integer studentId) {
        return getStudentGrades(studentId, null);
    }

    /**
     * Same as {@link #getStudentGrades(Integer)} but optionally restricts the
     * result to a single academic year. Pass {@code null} for "all years".
     *
     * The cohort-average computation in {@code cohortAverageFor} still walks
     * the full set of peer rows for each surviving grade (that lookup is
     * keyed on the row's own year/semester), so filtering here doesn't
     * corrupt the resit-threshold calculation.
     */
    @Transactional(readOnly = true)
    public List<GradeResponse> getStudentGrades(Integer studentId, Integer yearId) {
        List<Grade> rows = (yearId == null)
                ? gradeRepo.findByStudentUserIdAndDeletedFalse(studentId)
                : gradeRepo.findByStudentUserIdAndYearYearIdAndDeletedFalse(studentId, yearId);
        // Each row may belong to a different module/year/semester cohort, so we
        // compute the cohort average per row. Cheap because a student rarely
        // has more than a handful of grade rows.
        return rows.stream().map(g -> enrich(g, cohortAverageFor(g))).collect(Collectors.toList());
    }

    @Transactional(readOnly = true)
    public List<GradeResponse> getModuleGrades(Integer moduleId) {
        return getModuleGrades(moduleId, null);
    }

    /**
     * Same as {@link #getModuleGrades(Integer)} but only returns rows for the
     * requested semester. Pass {@code null} to get all semesters back.
     *
     * Important: the cohort-average computation still walks **all** rows for
     * the module so that the resit threshold for a returned row is computed
     * against its proper (year, semester) peer group. Filtering on the way
     * in would corrupt the average for the rows that *do* survive the filter.
     */
    @Transactional(readOnly = true)
    public List<GradeResponse> getModuleGrades(Integer moduleId, Integer semester) {
        List<Grade> rows = gradeRepo.findByModuleModuleIdAndDeletedFalse(moduleId);

        // Group by (year_id, semester) so we only walk the rows once when we
        // build per-cohort averages. A single module might host two different
        // promos (e.g. 2024-2025 and 2025-2026 students sharing a teacher) —
        // each promo's resit threshold has to come from its own average.
        Map<String, BigDecimal> avgByCohort = new HashMap<>();
        Map<String, long[]> sumCountByCohort = new HashMap<>();
        for (Grade g : rows) {
            BigDecimal fm = g.getFinalMark();
            if (fm == null) continue;
            String key = cohortKey(g);
            long[] sc = sumCountByCohort.computeIfAbsent(key, k -> new long[]{ 0L, 0L });
            // Store the sum in hundredths of a point to stay in long arithmetic
            // and avoid BigDecimal allocation in the inner loop.
            sc[0] += fm.multiply(BigDecimal.valueOf(100)).longValue();
            sc[1] += 1;
        }
        sumCountByCohort.forEach((k, sc) -> {
            if (sc[1] > 0) {
                avgByCohort.put(k,
                    BigDecimal.valueOf(sc[0])
                        .divide(BigDecimal.valueOf(sc[1] * 100L), 4, RoundingMode.HALF_UP));
            }
        });

        return rows.stream()
                // Filter rows AFTER the cohort average has been computed,
                // so the resit threshold still uses the full peer group.
                .filter(g -> semester == null || semester.equals(g.getSemester()))
                .map(g -> enrich(g, avgByCohort.get(cohortKey(g))))
                .collect(Collectors.toList());
    }

    /** Cache key for the (module, year, semester) cohort. Nulls render as "_". */
    private String cohortKey(Grade g) {
        Integer mid = g.getModule() != null ? g.getModule().getModuleId() : null;
        Integer yid = g.getYear()   != null ? g.getYear().getYearId()     : null;
        Integer sem = g.getSemester();
        return (mid == null ? "_" : mid) + "/"
             + (yid == null ? "_" : yid) + "/"
             + (sem == null ? "_" : sem);
    }

    /** Used by single-row callers that don't already have a cohort map. */
    private BigDecimal cohortAverageFor(Grade g) {
        Integer mid = g.getModule() != null ? g.getModule().getModuleId() : null;
        Integer yid = g.getYear()   != null ? g.getYear().getYearId()     : null;
        Integer sem = g.getSemester();
        if (mid == null || yid == null || sem == null) return null;

        List<Grade> cohort = gradeRepo.findByModuleModuleIdAndDeletedFalse(mid);
        long sumHundredths = 0L;
        long count = 0L;
        for (Grade other : cohort) {
            if (other.getFinalMark() == null) continue;
            Integer oyid = other.getYear()   != null ? other.getYear().getYearId() : null;
            Integer osem = other.getSemester();
            if (yid.equals(oyid) && sem.equals(osem)) {
                sumHundredths += other.getFinalMark()
                        .multiply(BigDecimal.valueOf(100)).longValue();
                count++;
            }
        }
        if (count == 0) return null;
        return BigDecimal.valueOf(sumHundredths)
                .divide(BigDecimal.valueOf(count * 100L), 4, RoundingMode.HALF_UP);
    }

    /**
     * Per-grade audit trail. Admin-only — gates are in the controller.
     * Returns oldest-first so the UI can render the change story top-down.
     */
    @Transactional(readOnly = true)
    public List<Map<String, Object>> getGradeHistory(Integer gradeId) {
        return historyRepo.findByGradeGradeIdOrderByChangedAtAsc(gradeId)
                .stream().map(this::historyToMap).collect(Collectors.toList());
    }

    /**
     * All grade-history rows for a student. Admin-only. Newest first, so
     * the most recent activity is at the top of the page.
     */
    @Transactional(readOnly = true)
    public List<Map<String, Object>> getStudentGradeHistory(Integer studentId) {
        return historyRepo.findByGradeStudentUserIdOrderByChangedAtDesc(studentId)
                .stream().map(this::historyToMap).collect(Collectors.toList());
    }

    /**
     * All grade-history rows for a module, newest first. Admin-only.
     * Used by the admin grade-audit page's "By module" tab.
     */
    @Transactional(readOnly = true)
    public List<Map<String, Object>> getModuleGradeHistory(Integer moduleId) {
        return historyRepo.findByGradeModuleModuleIdOrderByChangedAtDesc(moduleId)
                .stream().map(this::historyToMap).collect(Collectors.toList());
    }

    /**
     * Most recent grade changes across the whole system. Admin-only — used
     * by the audit page's "Recent activity" tab. {@code limit} is clamped to
     * a sensible range so a malformed query string can't ask for everything.
     */
    @Transactional(readOnly = true)
    public List<Map<String, Object>> getRecentHistory(int limit) {
        int clamped = Math.max(1, Math.min(limit, 200));
        return historyRepo.findRecent(PageRequest.of(0, clamped))
                .stream().map(this::historyToMap).collect(Collectors.toList());
    }

    // ───────────────────────────────────────────────────────────────────────
    // helpers
    // ───────────────────────────────────────────────────────────────────────

    private void recordHistory(Grade grade, Integer editorUserId,
                               BigDecimal oldMark, BigDecimal newMark, String reason) {
        try {
            GradeHistory h = new GradeHistory();
            h.setGrade(grade);
            if (editorUserId != null) {
                h.setChangedBy(userRepo.getReferenceById(editorUserId));
            }
            h.setOldFinalMark(oldMark);
            h.setNewFinalMark(newMark);
            h.setChangeReason(reason);
            h.setChangedAt(LocalDateTime.now());
            historyRepo.save(h);
        } catch (Exception ignored) {
            // Audit failure shouldn't roll back the grade change.
        }
    }

    /** Combine a system tag (like "[DELETED]") with an optional teacher reason. */
    private String composeReason(String tag, String userReason) {
        if (tag == null && (userReason == null || userReason.isBlank())) return null;
        if (tag == null) return userReason.trim();
        if (userReason == null || userReason.isBlank()) return tag;
        return tag + " " + userReason.trim();
    }

    /**
     * Compare two final marks for equality, treating null as a real value.
     * BigDecimal.equals() compares scale too — 12.0 vs 12.00 would mismatch
     * spuriously — so we use compareTo when both sides are present.
     */
    private boolean markEquals(BigDecimal a, BigDecimal b) {
        if (a == null && b == null) return true;
        if (a == null || b == null) return false;
        return a.compareTo(b) == 0;
    }

    private Map<String, Object> historyToMap(GradeHistory h) {
        Map<String, Object> r = new LinkedHashMap<>();
        r.put("history_id", h.getHistoryId());
        r.put("grade_id", h.getGrade() != null ? h.getGrade().getGradeId() : null);
        // Module/student info pulled through grade — useful for the per-student view
        // where each row needs to identify which module it belongs to.
        if (h.getGrade() != null) {
            if (h.getGrade().getModule() != null) {
                r.put("module_id", h.getGrade().getModule().getModuleId());
                r.put("module_name", h.getGrade().getModule().getName());
            }
            if (h.getGrade().getStudent() != null) {
                r.put("student_id", h.getGrade().getStudent().getUserId());
                r.put("student_name", h.getGrade().getStudent().getFullName());
            }
        }
        r.put("changed_by_id",   h.getChangedBy() != null ? h.getChangedBy().getUserId()   : null);
        r.put("changed_by_name", h.getChangedBy() != null ? h.getChangedBy().getFullName() : null);
        r.put("old_final_mark", h.getOldFinalMark());
        r.put("new_final_mark", h.getNewFinalMark());
        r.put("change_reason",  h.getChangeReason());
        r.put("changed_at",     h.getChangedAt());
        return r;
    }

    /**
     * Base mapping — fields that come directly off the Grade entity.
     * Kept simple so save/restore paths keep working unchanged.
     */
    private GradeResponse toResponse(Grade g) {
        return baseBuilder(g).build();
    }

    /**
     * Same as {@link #toResponse(Grade)} but with the three derived fields:
     *
     *   - studentNumber  — looked up from StudentProfile
     *   - absenceCount + presenceMark — for the same (module, year, semester)
     *     as this grade, counted from the attendance table
     *   - needsResit     — finalMark < 0.6 × cohortAvg (or null when no
     *                      cohort average is available)
     *
     * The cohort average is passed in by the caller because the natural
     * caller (getModuleGrades) computes it once for the whole list, which
     * avoids an O(n²) walk through every row's cohort.
     */
    private GradeResponse enrich(Grade g, BigDecimal cohortAvg) {
        GradeResponse.Builder b = baseBuilder(g);

        // ── Student number (from StudentProfile) ──────────────────────────
        if (g.getStudent() != null) {
            studentProfileRepo.findByUserUserId(g.getStudent().getUserId())
                    .ifPresent(sp -> b.studentNumber(sp.getStudentIdNumber()));
        }

        // ── Presence component (counts absences in this module-semester) ──
        if (g.getStudent() != null && g.getModule() != null && g.getYear() != null && g.getSemester() != null) {
            LocalDateTime[] window = semesterWindow(g.getYear().getLabel(), g.getSemester());
            if (window != null) {
                long absences = attendanceRepo.countAbsencesForModuleInWindow(
                        g.getStudent().getUserId(),
                        g.getModule().getModuleId(),
                        window[0], window[1]);
                b.absenceCount((int) absences);
                // Spec: 0 points once the count exceeds 4, otherwise full marks.
                b.presenceMark(absences > 4
                        ? BigDecimal.ZERO
                        : new BigDecimal("20.00"));
            }
        }

        // ── Resit eligibility ─────────────────────────────────────────────
        // A student is concerned with the resit when their final mark is
        // strictly less than 60% of the class average for the same module
        // in the same year + semester. Older promos sit in different
        // (year_id, semester) cohorts so they cannot contaminate this number.
        BigDecimal fm = g.getFinalMark();
        if (fm != null && cohortAvg != null) {
            BigDecimal threshold = cohortAvg
                    .multiply(new BigDecimal("0.6"))
                    .setScale(4, RoundingMode.HALF_UP);
            b.needsResit(fm.compareTo(threshold) < 0);
        }

        return b.build();
    }

    private GradeResponse.Builder baseBuilder(Grade g) {
        // Look up the student's profile so we can attach the group number and
        // section name to every grade row. The profile is optional (admin/
        // legacy rows may not have one), so we treat a missing profile as
        // "no group / no section" rather than failing the whole row.
        Integer groupNumber = null;
        String  sectionName = null;
        String  studentNumber = null;
        if (g.getStudent() != null) {
            var profileOpt = studentProfileRepo.findByUserUserId(g.getStudent().getUserId());
            if (profileOpt.isPresent()) {
                var p = profileOpt.get();
                if (p.getGroup() != null)   groupNumber = p.getGroup().getGroupNumber();
                if (p.getSection() != null) sectionName = p.getSection().getName();
                studentNumber = p.getStudentIdNumber();
            }
        }
        return GradeResponse.builder()
                .gradeId(g.getGradeId())
                .studentId(g.getStudent()  != null ? g.getStudent().getUserId()   : null)
                .studentName(g.getStudent() != null ? g.getStudent().getFullName() : null)
                .studentNumber(studentNumber)
                .groupNumber(groupNumber)
                .studentSectionName(sectionName)
                .moduleId(g.getModule()    != null ? g.getModule().getModuleId()  : null)
                .moduleName(g.getModule()  != null ? g.getModule().getName()      : null)
                .coefficient(g.getModule() != null && g.getModule().getCoefficient() != null
                             ? g.getModule().getCoefficient() : 1)
                .semester(g.getSemester())
                .yearId(g.getYear() != null ? g.getYear().getYearId() : null)
                .academicPeriod(g.getYear() != null ? g.getYear().getLabel()      : null)
                .midtermMark(g.getMidtermMark())
                .continuousAssessmentMark(g.getContinuousAssessmentMark())
                .finalExamMark(g.getFinalExamMark())
                .oralResit(g.getOralResit())
                .writtenResit(g.getWrittenResit())
                .finalMark(g.getFinalMark())
                .isDeleted(g.isDeleted());
    }

    /**
     * Maps an academic-year label like "2025-2026" and a semester (1 or 2)
     * into the half-open datetime window we use to bucket attendance rows.
     *
     *   Sem 1 → Sep 1 (start year) → Feb 1 (end year)
     *   Sem 2 → Feb 1 (end year)   → Sep 1 (end year)
     *
     * Returns null if the label can't be parsed — the caller treats that as
     * "we can't compute presence", which leaves the field blank rather than
     * fabricating a wrong number.
     */
    private LocalDateTime[] semesterWindow(String yearLabel, Integer semester) {
        if (yearLabel == null || semester == null) return null;
        int startYear;
        try {
            // Accept "YYYY-YYYY" or "YYYY" or "YYYY/YY".
            String head = yearLabel.replaceAll("[^0-9].*", "");
            if (head.length() < 4) return null;
            startYear = Integer.parseInt(head.substring(0, 4));
        } catch (Exception e) {
            return null;
        }
        if (semester == 1) {
            return new LocalDateTime[] {
                LocalDate.of(startYear,     Month.SEPTEMBER, 1).atStartOfDay(),
                LocalDate.of(startYear + 1, Month.FEBRUARY,  1).atStartOfDay()
            };
        } else if (semester == 2) {
            return new LocalDateTime[] {
                LocalDate.of(startYear + 1, Month.FEBRUARY,  1).atStartOfDay(),
                LocalDate.of(startYear + 1, Month.SEPTEMBER, 1).atStartOfDay()
            };
        }
        return null;
    }
}
