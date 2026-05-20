package com.university.backend.controller;

import com.university.backend.entity.User;
import com.university.backend.repository.UserRepository;
import com.university.backend.service.JustificationService;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.core.userdetails.UserDetails;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.multipart.MultipartFile;

import java.util.List;
import java.util.Map;

/**
 * Endpoints for the absence-justification workflow.
 *
 *  POST  /api/justifications/{attendanceId}            (student)  submit
 *  GET   /api/justifications/pending                   (admin)    list pending
 *  POST  /api/justifications/{attendanceId}/review     (admin)    approve / reject
 */
@RestController
@RequestMapping("/api/justifications")
public class JustificationController {

    private final JustificationService justificationService;
    private final UserRepository userRepository;

    public JustificationController(JustificationService justificationService, UserRepository userRepository) {
        this.justificationService = justificationService;
        this.userRepository = userRepository;
    }


    /** Student submits a justification with reason + supporting file. */
    @PostMapping(value = "/{attendanceId}", consumes = "multipart/form-data")
    @PreAuthorize("hasAuthority('STUDENT')")
    public ResponseEntity<?> submit(@PathVariable Integer attendanceId,
                                    @RequestParam("reason") String reason,
                                    @RequestPart("file") MultipartFile file,
                                    @AuthenticationPrincipal UserDetails principal) {
        Integer studentId = resolveId(principal);
        try {
            Map<String, Object> dto = justificationService.submit(attendanceId, studentId, reason, file);
            return ResponseEntity.ok(dto);
        } catch (AccessDeniedException e) {
            return ResponseEntity.status(403).body(Map.of("error", e.getMessage()));
        } catch (IllegalArgumentException | IllegalStateException e) {
            return ResponseEntity.badRequest().body(Map.of("error", e.getMessage()));
        }
    }

    /** Admin: list every justification awaiting review. */
    @GetMapping("/pending")
    @PreAuthorize("hasAuthority('ADMIN')")
    public ResponseEntity<List<Map<String, Object>>> listPending() {
        return ResponseEntity.ok(justificationService.listPending());
    }

    /** Admin: approve or reject a pending justification. */
    @PostMapping("/{attendanceId}/review")
    @PreAuthorize("hasAuthority('ADMIN')")
    public ResponseEntity<?> review(@PathVariable Integer attendanceId,
                                    @RequestBody Map<String, Object> body,
                                    @AuthenticationPrincipal UserDetails principal) {
        Integer adminId = resolveId(principal);
        Object approveRaw = body == null ? null : body.get("approve");
        if (!(approveRaw instanceof Boolean)) {
            return ResponseEntity.badRequest().body(Map.of("error", "'approve' (boolean) is required."));
        }
        String note = body.get("note") == null ? null : String.valueOf(body.get("note"));

        try {
            Map<String, Object> dto = justificationService.review(
                    attendanceId, adminId, (Boolean) approveRaw, note);
            return ResponseEntity.ok(dto);
        } catch (AccessDeniedException e) {
            return ResponseEntity.status(403).body(Map.of("error", e.getMessage()));
        } catch (IllegalStateException e) {
            return ResponseEntity.badRequest().body(Map.of("error", e.getMessage()));
        }
    }

    private Integer resolveId(UserDetails p) {
        return userRepository.findByUsername(p.getUsername())
                .map(User::getUserId)
                .orElseThrow(() -> new RuntimeException("User not found"));
    }
}
