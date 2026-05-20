package com.university.backend.controller;

import com.university.backend.dto.request.GradeRequest;
import com.university.backend.dto.response.GradeResponse;
import com.university.backend.enums.UserRole;
import com.university.backend.repository.TimetableRepository;
import com.university.backend.repository.UserRepository;
import com.university.backend.service.GradeService;
import jakarta.validation.Valid;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.*;

import java.util.List;
import java.util.Map;

@RestController
@RequestMapping("/api/grades")
public class GradeController {

    private final GradeService gradeService;
    private final UserRepository userRepository;
    private final TimetableRepository timetableRepository;
    private final com.university.backend.service.AssignmentService assignmentService;

    public GradeController(GradeService gradeService, UserRepository userRepository,
                           TimetableRepository timetableRepository,
                           com.university.backend.service.AssignmentService assignmentService) {
        this.gradeService = gradeService;
        this.userRepository = userRepository;
        this.timetableRepository = timetableRepository;
        this.assignmentService = assignmentService;
    }

    @PostMapping
    @PreAuthorize("hasAnyAuthority('TEACHER', 'ADMIN')")
    public ResponseEntity<GradeResponse> saveGrade(@Valid @RequestBody GradeRequest req,
                                                   Authentication authentication) {
        var caller = userRepository.findByUsername(authentication.getName()).orElseThrow();
        // Reason is optional — if the front-end sends it, it's piped into the
        // audit log. We expose it as a request attribute on GradeRequest below
        // so we don't break callers that don't know about it.
        return ResponseEntity.ok(
            gradeService.saveGrade(req, caller.getUserId(), req.getReason()));
    }

    @GetMapping("/student/{studentId}")
    public ResponseEntity<List<GradeResponse>> getStudentGrades(
            @PathVariable Integer studentId,
            @RequestParam(value = "year_id", required = false) Integer yearId,
            Authentication authentication) {

        var caller = userRepository.findByUsername(authentication.getName())
                .orElseThrow();

        boolean isStudent = caller.getRole() == UserRole.STUDENT;
        boolean isOwnData = caller.getUserId().equals(studentId);

        if (isStudent && !isOwnData) {
            throw new AccessDeniedException("Students can only view their own grades");
        }

        return ResponseEntity.ok(gradeService.getStudentGrades(studentId, yearId));
    }

    @GetMapping("/module/{moduleId}")
    @PreAuthorize("hasAnyAuthority('TEACHER', 'ADMIN')")
    public ResponseEntity<List<GradeResponse>> getModuleGrades(@PathVariable Integer moduleId,
                                                               @RequestParam(value = "semester", required = false) Integer semester,
                                                               Authentication authentication) {
        var caller = userRepository.findByUsername(authentication.getName()).orElseThrow();
        // Teachers can only see grades for modules they actually teach.
        // Admins pass through.
        if (caller.getRole() == UserRole.TEACHER
                && !timetableRepository.existsByTeacherUserIdAndModuleModuleId(caller.getUserId(), moduleId)) {
            throw new AccessDeniedException("You can only view grades for modules you teach.");
        }
        return ResponseEntity.ok(gradeService.getModuleGrades(moduleId, semester));
    }

    /**
     * Soft-delete a grade. Reason is optional — pass via ?reason=...
     * Teachers + admins only (enforced by @PreAuthorize). The service
     * re-checks at runtime defense-in-depth.
     */
    @DeleteMapping("/{gradeId}")
    @PreAuthorize("hasAnyAuthority('TEACHER', 'ADMIN')")
    public ResponseEntity<?> deleteGrade(@PathVariable Integer gradeId,
                                         @RequestParam(required = false) String reason,
                                         Authentication authentication) {
        var caller = userRepository.findByUsername(authentication.getName()).orElseThrow();
        try {
            gradeService.deleteGrade(gradeId, caller.getUserId(), reason);
            return ResponseEntity.ok(Map.of("ok", true));
        } catch (SecurityException e) {
            return ResponseEntity.status(403).body(Map.of("error", e.getMessage()));
        } catch (RuntimeException e) {
            return ResponseEntity.status(404).body(Map.of("error", e.getMessage()));
        }
    }

    /** Restore a previously soft-deleted grade. */
    @PostMapping("/{gradeId}/restore")
    @PreAuthorize("hasAnyAuthority('TEACHER', 'ADMIN')")
    public ResponseEntity<?> restoreGrade(@PathVariable Integer gradeId,
                                          @RequestBody(required = false) Map<String, String> body,
                                          Authentication authentication) {
        var caller = userRepository.findByUsername(authentication.getName()).orElseThrow();
        String reason = body != null ? body.get("reason") : null;
        try {
            return ResponseEntity.ok(gradeService.restoreGrade(gradeId, caller.getUserId(), reason));
        } catch (SecurityException e) {
            return ResponseEntity.status(403).body(Map.of("error", e.getMessage()));
        } catch (RuntimeException e) {
            return ResponseEntity.status(404).body(Map.of("error", e.getMessage()));
        }
    }

    /**
     * Audit log for a single grade. Admin-only — students see notifications
     * for changes, but the actual log (with old/new and "changed by") is a
     * staff tool only. Students who want to view changes to their OWN grades
     * use /grades/my/history?grade_id=… instead.
     */
    @GetMapping("/{gradeId}/history")
    @PreAuthorize("hasAuthority('ADMIN')")
    public ResponseEntity<List<Map<String, Object>>> getGradeHistory(@PathVariable Integer gradeId) {
        return ResponseEntity.ok(gradeService.getGradeHistory(gradeId));
    }

    /** Audit log for all grades belonging to a module. Admin-only. */
    @GetMapping("/module/{moduleId}/history")
    @PreAuthorize("hasAuthority('ADMIN')")
    public ResponseEntity<List<Map<String, Object>>> getModuleGradeHistory(
            @PathVariable Integer moduleId) {
        return ResponseEntity.ok(gradeService.getModuleGradeHistory(moduleId));
    }

    /** Audit log for all grades belonging to a student. Admin-only. */
    @GetMapping("/student/{studentId}/history")
    @PreAuthorize("hasAuthority('ADMIN')")
    public ResponseEntity<List<Map<String, Object>>> getStudentGradeHistory(
            @PathVariable Integer studentId) {
        return ResponseEntity.ok(gradeService.getStudentGradeHistory(studentId));
    }

    /**
     * Caller's own grade history. Any authenticated student can view changes
     * to their own grades — that's their data, and it's the natural answer to
     * "why did my grade for X change?" No admin gate.
     *
     * Optional ?grade_id=N filter narrows to a single grade. The filter runs
     * after the per-student fetch, so a student passing someone else's
     * grade_id just gets back an empty list — no leak.
     */
    @GetMapping("/my/history")
    public ResponseEntity<List<Map<String, Object>>> getMyHistory(
            @RequestParam(value = "grade_id", required = false) Integer gradeId,
            Authentication authentication) {
        var caller = userRepository.findByUsername(authentication.getName()).orElseThrow();
        List<Map<String, Object>> rows = gradeService.getStudentGradeHistory(caller.getUserId());
        if (gradeId != null) {
            rows = rows.stream()
                .filter(r -> gradeId.equals(r.get("grade_id")))
                .toList();
        }
        return ResponseEntity.ok(rows);
    }

    /**
     * Most recent grade changes across all students. Admin-only.
     * Used by the admin audit page's "Recent activity" tab so the admin can
     * see what's been edited lately without picking a student first.
     */
    @GetMapping("/history/recent")
    @PreAuthorize("hasAuthority('ADMIN')")
    public ResponseEntity<List<Map<String, Object>>> getRecentHistory(
            @RequestParam(value = "limit", required = false, defaultValue = "50") int limit) {
        return ResponseEntity.ok(gradeService.getRecentHistory(limit));
    }

    /**
     * GET /api/grades/suggest-ca?student_id=X&module_id=Y
     * Returns a suggested continuous-assessment mark computed from the
     * student's graded assignments in this module. The teacher decides
     * whether to use the suggestion or override it — we don't write
     * anything to the grades table here.
     *
     * Permission: same as grade entry — teachers and admins.
     */
    @GetMapping("/suggest-ca")
    @PreAuthorize("hasAnyAuthority('TEACHER', 'ADMIN')")
    public ResponseEntity<Map<String, Object>> suggestCa(
            @RequestParam("student_id") Integer studentId,
            @RequestParam("module_id")  Integer moduleId,
            Authentication authentication) {
        var caller = userRepository.findByUsername(authentication.getName()).orElseThrow();
        if (caller.getRole() == UserRole.TEACHER
                && !timetableRepository.existsByTeacherUserIdAndModuleModuleId(caller.getUserId(), moduleId)) {
            throw new AccessDeniedException("You can only see suggestions for modules you teach.");
        }
        return ResponseEntity.ok(assignmentService.suggestCa(studentId, moduleId));
    }
}
