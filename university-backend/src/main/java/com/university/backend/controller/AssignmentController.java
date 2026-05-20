package com.university.backend.controller;

import com.university.backend.entity.User;
import com.university.backend.repository.UserRepository;
import com.university.backend.service.AssignmentService;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.core.userdetails.UserDetails;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.multipart.MultipartFile;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;

@RestController
@RequestMapping("/api/assignments")
public class AssignmentController {

    private final AssignmentService assignmentService;
    private final UserRepository    userRepository;

    public AssignmentController(AssignmentService assignmentService, UserRepository userRepository) {
        this.assignmentService = assignmentService;
        this.userRepository = userRepository;
    }


    /**
     * GET /api/assignments — list view, scoped by caller role.
     * Student → only their enrolled-module assignments.
     * Teacher → only ones they own.
     * Admin   → all published assignments.
     */
    @GetMapping
    public ResponseEntity<List<Map<String, Object>>> list(@AuthenticationPrincipal UserDetails principal) {
        User u = userRepository.findByUsername(principal.getUsername())
                .orElseThrow(() -> new RuntimeException("User not found"));
        switch (u.getRole()) {
            case STUDENT: return ResponseEntity.ok(assignmentService.listForStudent(u.getUserId()));
            case TEACHER: return ResponseEntity.ok(assignmentService.listForTeacher(u.getUserId()));
            case ADMIN:   return ResponseEntity.ok(assignmentService.listForAdmin());
            default:      return ResponseEntity.ok(List.of());
        }
    }

    @GetMapping("/{assignmentId}")
    public ResponseEntity<?> getDetail(@PathVariable Integer assignmentId,
                                       @AuthenticationPrincipal UserDetails principal) {
        Integer uid = resolveId(principal);
        try {
            return ResponseEntity.ok(assignmentService.getDetail(assignmentId, uid));
        } catch (RuntimeException e) {
            return ResponseEntity.status(404).body(Map.of("error", e.getMessage()));
        }
    }

    /** Teacher creates an assignment. Multipart so an attachment can come in the same request. */
    @PostMapping(consumes = "multipart/form-data")
    @PreAuthorize("hasAnyAuthority('TEACHER', 'ADMIN')")
    public ResponseEntity<?> create(
            @RequestParam("module_id")           Integer moduleId,
            @RequestParam(value = "group_id", required = false) Integer groupId,
            @RequestParam("title")               String title,
            @RequestParam("description")         String description,
            @RequestParam("due_at")
                @DateTimeFormat(iso = DateTimeFormat.ISO.DATE_TIME) LocalDateTime dueAt,
            @RequestParam(value = "max_points", required = false, defaultValue = "20") BigDecimal maxPoints,
            @RequestParam(value = "allow_late", required = false, defaultValue = "true") boolean allowLate,
            @RequestParam(value = "file", required = false) MultipartFile file,
            @AuthenticationPrincipal UserDetails principal) {
        Integer teacherId = resolveId(principal);
        try {
            return ResponseEntity.status(201).body(
                assignmentService.create(teacherId, moduleId, groupId, title, description,
                                         dueAt, maxPoints, allowLate, file));
        } catch (IllegalArgumentException e) {
            return ResponseEntity.badRequest().body(Map.of("error", e.getMessage()));
        }
    }

    @DeleteMapping("/{assignmentId}")
    @PreAuthorize("hasAnyAuthority('TEACHER', 'ADMIN')")
    public ResponseEntity<?> delete(@PathVariable Integer assignmentId,
                                    @AuthenticationPrincipal UserDetails principal) {
        try {
            assignmentService.delete(assignmentId, resolveId(principal));
            return ResponseEntity.ok(Map.of("ok", true));
        } catch (RuntimeException e) {
            return ResponseEntity.status(403).body(Map.of("error", e.getMessage()));
        }
    }

    /** Student submits / re-submits. Multipart. */
    @PostMapping(value = "/{assignmentId}/submit", consumes = "multipart/form-data")
    @PreAuthorize("hasAuthority('STUDENT')")
    public ResponseEntity<?> submit(@PathVariable Integer assignmentId,
                                    @RequestParam(value = "comment", required = false) String comment,
                                    @RequestParam("file") MultipartFile file,
                                    @AuthenticationPrincipal UserDetails principal) {
        try {
            return ResponseEntity.status(201).body(
                assignmentService.submit(assignmentId, resolveId(principal), comment, file));
        } catch (IllegalArgumentException e) {
            return ResponseEntity.badRequest().body(Map.of("error", e.getMessage()));
        } catch (RuntimeException e) {
            return ResponseEntity.status(403).body(Map.of("error", e.getMessage()));
        }
    }

    /** Teacher grades a submission. JSON body: { grade, feedback } */
    @PostMapping("/submissions/{submissionId}/grade")
    @PreAuthorize("hasAnyAuthority('TEACHER', 'ADMIN')")
    public ResponseEntity<?> grade(@PathVariable Integer submissionId,
                                   @RequestBody Map<String, Object> body,
                                   @AuthenticationPrincipal UserDetails principal) {
        BigDecimal grade = null;
        Object g = body.get("grade");
        if (g != null && !String.valueOf(g).isBlank()) {
            try { grade = new BigDecimal(String.valueOf(g)); }
            catch (NumberFormatException e) {
                return ResponseEntity.badRequest().body(Map.of("error", "Invalid grade."));
            }
        }
        String feedback = body.get("feedback") == null ? null : String.valueOf(body.get("feedback"));

        try {
            return ResponseEntity.ok(assignmentService.grade(submissionId, resolveId(principal), grade, feedback));
        } catch (IllegalArgumentException e) {
            return ResponseEntity.badRequest().body(Map.of("error", e.getMessage()));
        } catch (RuntimeException e) {
            return ResponseEntity.status(403).body(Map.of("error", e.getMessage()));
        }
    }

    /**
     * GET /api/assignments/grading-queue
     * Returns ungraded submissions across all this teacher's assignments,
     * newest-first. Used by the teacher dashboard "to-grade" widget.
     */
    @GetMapping("/grading-queue")
    @PreAuthorize("hasAnyAuthority('TEACHER', 'ADMIN')")
    public ResponseEntity<List<Map<String, Object>>> gradingQueue(
            @AuthenticationPrincipal UserDetails principal) {
        return ResponseEntity.ok(assignmentService.getGradingQueue(resolveId(principal)));
    }

    private Integer resolveId(UserDetails p) {
        return userRepository.findByUsername(p.getUsername())
            .map(User::getUserId)
            .orElseThrow(() -> new RuntimeException("User not found"));
    }
}
