package com.university.backend.controller;

import com.university.backend.entity.User;
import com.university.backend.repository.UserRepository;
import com.university.backend.service.BackupService;
import com.university.backend.service.BulkOpsService;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.core.userdetails.UserDetails;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.multipart.MultipartFile;

import java.io.IOException;
import java.util.List;
import java.util.Map;

/**
 * Admin-only bulk operations & system-management endpoints.
 *
 * Grouped here rather than scattered across AdminController because they
 * share the same authn rule (ADMIN), the same response shape (status +
 * structured result list), and the same audit need (every call writes a
 * row to either export_logs or system_backups). Keeping them on one path
 * prefix (/api/admin/...) means SecurityConfig's existing matcher already
 * covers them — no changes needed there.
 *
 * All endpoints are intentionally synchronous. CSV imports of a few
 * hundred rows finish in well under a second; a pg_dump of a university
 * database is a few seconds. If either grows past ~30s we should switch
 * to an async/job-id pattern, but that complexity isn't warranted yet.
 */
@RestController
@RequestMapping("/api/admin")
@PreAuthorize("hasAuthority('ADMIN')")
public class AdminBulkController {

    private final BulkOpsService bulkOpsService;
    private final BackupService  backupService;
    private final UserRepository userRepository;

    public AdminBulkController(BulkOpsService bulkOpsService, BackupService backupService, UserRepository userRepository) {
        this.bulkOpsService = bulkOpsService;
        this.backupService = backupService;
        this.userRepository = userRepository;
    }


    // ──────────────────────────────────────────────────────────────
    // CSV USER IMPORT
    // ──────────────────────────────────────────────────────────────

    /**
     * POST /api/admin/users/import-csv
     *
     * Multipart form: file=<csv>, send_welcome_emails=true|false (default true)
     *
     * Response: {
     *   created: [{ row, username, user_id }, ...],
     *   skipped: [{ row, username?, error }, ...],
     *   total:   <int>
     * }
     *
     * Returns 200 even when some rows fail — the response shape always tells
     * the admin exactly what worked and what didn't. A blanket 400 would
     * force them to re-upload the whole file blind.
     */
    @PostMapping("/users/import-csv")
    public ResponseEntity<?> importUsersCsv(
            @RequestParam("file") MultipartFile file,
            @RequestParam(value = "send_welcome_emails", defaultValue = "true") boolean sendEmails) {

        if (file == null || file.isEmpty()) {
            return ResponseEntity.badRequest().body(Map.of("error", "CSV file is required"));
        }
        // 5 MB is plenty — a CSV of 50k users with this many columns is well
        // under 5 MB. Anything bigger smells like the wrong file.
        if (file.getSize() > 5L * 1024 * 1024) {
            return ResponseEntity.badRequest().body(
                    Map.of("error", "CSV file is too large (max 5 MB)."));
        }
        try {
            Map<String, Object> result = bulkOpsService.importUsersCsv(file.getBytes(), sendEmails);
            return ResponseEntity.ok(result);
        } catch (IOException e) {
            return ResponseEntity.badRequest().body(
                    Map.of("error", "Could not read the uploaded file: " + e.getMessage()));
        } catch (RuntimeException e) {
            return ResponseEntity.badRequest().body(
                    Map.of("error", e.getMessage()));
        }
    }

    // ──────────────────────────────────────────────────────────────
    // BULK ENROLL
    // ──────────────────────────────────────────────────────────────

    /**
     * POST /api/admin/modules/{moduleId}/bulk-enroll
     * Body: { "student_ids": [1, 2, 3, ...] }
     *
     * Response: {
     *   enrolled: [...],
     *   already_enrolled: [...],
     *   not_found: [...],
     *   total_requested: <int>
     * }
     */
    @PostMapping("/modules/{moduleId}/bulk-enroll")
    public ResponseEntity<?> bulkEnroll(@PathVariable Integer moduleId,
                                        @RequestBody Map<String, Object> body) {
        Object idsRaw = body.get("student_ids");
        if (!(idsRaw instanceof List<?>)) {
            return ResponseEntity.badRequest().body(
                    Map.of("error", "student_ids must be a JSON array of integers"));
        }
        List<Integer> ids;
        try {
            ids = ((List<?>) idsRaw).stream()
                    .map(v -> v == null ? null : Integer.valueOf(v.toString()))
                    .toList();
        } catch (NumberFormatException nfe) {
            return ResponseEntity.badRequest().body(
                    Map.of("error", "student_ids contains a non-integer value: " + nfe.getMessage()));
        }
        try {
            return ResponseEntity.ok(bulkOpsService.bulkEnroll(moduleId, ids));
        } catch (RuntimeException e) {
            return ResponseEntity.badRequest().body(Map.of("error", e.getMessage()));
        }
    }

    // ──────────────────────────────────────────────────────────────
    // EXPORT LOGS
    // ──────────────────────────────────────────────────────────────

    /**
     * POST /api/admin/exports/log
     * Body: { "table_exported": "grades" | "attendance" | "transcripts", "format": "pdf" }
     *
     * Admin-only entry point. Non-admin users (students exporting their own
     * transcripts, teachers exporting attendance reports) hit the parallel
     * endpoint POST /api/exports/log exposed by {@link ExportLogController},
     * which forwards to the same service method.
     */
    @PostMapping("/exports/log")
    public ResponseEntity<?> logExport(@RequestBody Map<String, String> body,
                                       @AuthenticationPrincipal UserDetails principal) {
        Integer userId = resolveUserId(principal);
        try {
            return ResponseEntity.ok(bulkOpsService.logExport(
                    userId,
                    body.get("table_exported"),
                    body.get("format")));
        } catch (RuntimeException e) {
            return ResponseEntity.badRequest().body(Map.of("error", e.getMessage()));
        }
    }

    /** GET /api/admin/exports?limit=50 */
    @GetMapping("/exports")
    public ResponseEntity<?> listExports(
            @RequestParam(value = "limit", required = false) Integer limit) {
        return ResponseEntity.ok(bulkOpsService.listExports(limit));
    }

    // ──────────────────────────────────────────────────────────────
    // BACKUPS
    // ──────────────────────────────────────────────────────────────

    /**
     * POST /api/admin/backups
     * Trigger a pg_dump-backed backup. Response includes the row id and
     * final status (SUCCESS, FAILED, SKIPPED). See BackupService for the
     * status semantics.
     */
    @PostMapping("/backups")
    public ResponseEntity<?> createBackup(@AuthenticationPrincipal UserDetails principal) {
        Integer adminId = resolveUserId(principal);
        Map<String, Object> result = backupService.createBackup(adminId);
        // Even on SKIPPED/FAILED we return 200 with status in the body — the
        // operation logically completed (a row was written, we have a report).
        // A 500 here would lose the row ID and the admin couldn't go look it
        // up in the backup history.
        return ResponseEntity.ok(result);
    }

    /** GET /api/admin/backups — last 50 backup attempts, newest first. */
    @GetMapping("/backups")
    public ResponseEntity<?> listBackups() {
        return ResponseEntity.ok(backupService.listBackups());
    }

    // ──────────────────────────────────────────────────────────────
    // Helpers
    // ──────────────────────────────────────────────────────────────

    /** Returns the calling user's id or null if not resolvable. */
    private Integer resolveUserId(UserDetails principal) {
        if (principal == null) return null;
        return userRepository.findByUsername(principal.getUsername())
                .map(User::getUserId)
                .orElse(null);
    }
}
