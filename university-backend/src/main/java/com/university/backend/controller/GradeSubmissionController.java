package com.university.backend.controller;

import com.university.backend.entity.User;
import com.university.backend.repository.UserRepository;
import com.university.backend.service.GradeSubmissionService;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.core.userdetails.UserDetails;
import org.springframework.web.bind.annotation.*;

import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;

/**
 * Endpoints for the Grade Submission Request workflow.
 *
 * Admin endpoints  (/api/grade-submissions/admin/*)  → ADMIN only
 * Teacher endpoint (/api/grade-submissions/my)        → TEACHER (or ADMIN)
 */
@RestController
@RequestMapping("/api/grade-submissions")
public class GradeSubmissionController {

    private final GradeSubmissionService service;
    private final UserRepository userRepo;

    public GradeSubmissionController(GradeSubmissionService service, UserRepository userRepo) {
        this.service = service;
        this.userRepo = userRepo;
    }

    // ── Admin ─────────────────────────────────────────────────────────────────

    /**
     * POST /api/grade-submissions/admin
     * Body: { teacher_id, module_id, semester, deadline? }
     * Creates (or resets) a grade-submission request and notifies the teacher.
     */
    @PostMapping("/admin")
    @PreAuthorize("hasAuthority('ADMIN')")
    public ResponseEntity<?> create(@RequestBody Map<String, Object> body,
                                    @AuthenticationPrincipal UserDetails principal) {
        Integer adminId = resolveId(principal);
        Integer teacherId = (Integer) body.get("teacher_id");
        Integer moduleId  = (Integer) body.get("module_id");
        Integer semester  = (Integer) body.get("semester");
        String deadlineStr = body.containsKey("deadline") ? (String) body.get("deadline") : null;
        LocalDateTime deadline = deadlineStr != null && !deadlineStr.isBlank()
                ? LocalDateTime.parse(deadlineStr)
                : null;

        if (teacherId == null || moduleId == null || semester == null) {
            return ResponseEntity.badRequest()
                    .body(Map.of("error", "teacher_id, module_id and semester are required"));
        }
        return ResponseEntity.ok(service.createRequest(teacherId, moduleId, semester, deadline, adminId));
    }

    /** GET /api/grade-submissions/admin — all requests across all teachers. */
    @GetMapping("/admin")
    @PreAuthorize("hasAuthority('ADMIN')")
    public ResponseEntity<List<Map<String, Object>>> getAll() {
        return ResponseEntity.ok(service.getAllRequests());
    }

    /** DELETE /api/grade-submissions/admin/{id} — cancel a request. */
    @DeleteMapping("/admin/{id}")
    @PreAuthorize("hasAuthority('ADMIN')")
    public ResponseEntity<?> delete(@PathVariable Integer id) {
        service.deleteRequest(id);
        return ResponseEntity.ok(Map.of("ok", true));
    }

    // ── Teacher ───────────────────────────────────────────────────────────────

    /** GET /api/grade-submissions/my — teacher sees their own requests. */
    @GetMapping("/my")
    @PreAuthorize("hasAnyAuthority('TEACHER','ADMIN')")
    public ResponseEntity<List<Map<String, Object>>> getMy(
            @AuthenticationPrincipal UserDetails principal) {
        return ResponseEntity.ok(service.getRequestsForTeacher(resolveId(principal)));
    }

    // ── Helpers ───────────────────────────────────────────────────────────────

    private Integer resolveId(UserDetails p) {
        return userRepo.findByUsername(p.getUsername())
                .map(User::getUserId)
                .orElseThrow(() -> new RuntimeException("User not found"));
    }
}
