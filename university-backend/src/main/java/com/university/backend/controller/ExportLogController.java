package com.university.backend.controller;

import com.university.backend.entity.User;
import com.university.backend.repository.UserRepository;
import com.university.backend.service.BulkOpsService;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.core.userdetails.UserDetails;
import org.springframework.web.bind.annotation.*;

import java.util.Map;

/**
 * Lightweight, non-admin endpoint for logging client-side PDF exports.
 *
 * Lives at /api/exports/log rather than /api/admin/exports/log so that
 * students exporting their own transcripts and teachers exporting attendance
 * reports — neither of whom has the ADMIN authority — can still record the
 * event. The admin counterpart in {@link AdminBulkController} stays for
 * symmetry with the rest of /api/admin/, but both paths share the same
 * service method, so there's only one place to look for the audit logic.
 *
 * No GET endpoint here: only admins should see the full export history.
 */
@RestController
@RequestMapping("/api/exports")
public class ExportLogController {

    private final BulkOpsService bulkOpsService;
    private final UserRepository userRepository;

    public ExportLogController(BulkOpsService bulkOpsService, UserRepository userRepository) {
        this.bulkOpsService = bulkOpsService;
        this.userRepository = userRepository;
    }


    @PostMapping("/log")
    public ResponseEntity<?> log(@RequestBody Map<String, String> body,
                                 @AuthenticationPrincipal UserDetails principal) {
        Integer userId = principal == null ? null
                : userRepository.findByUsername(principal.getUsername())
                        .map(User::getUserId).orElse(null);
        try {
            return ResponseEntity.ok(bulkOpsService.logExport(
                    userId,
                    body.get("table_exported"),
                    body.get("format")));
        } catch (RuntimeException e) {
            return ResponseEntity.badRequest().body(Map.of("error", e.getMessage()));
        }
    }
}
