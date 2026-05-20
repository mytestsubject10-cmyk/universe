package com.university.backend.controller;

import com.university.backend.entity.User;
import com.university.backend.repository.UserRepository;
import com.university.backend.service.OfficeHourService;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.core.userdetails.UserDetails;
import org.springframework.web.bind.annotation.*;

import java.util.Map;

/**
 * Office-hour CRUD.
 *
 *  GET    /api/office-hours/teacher/{id}    → public read for any authenticated user
 *  GET    /api/office-hours/me              → caller's own (teacher only)
 *  POST   /api/office-hours                 → teacher creates one for themselves
 *  PUT    /api/office-hours/{id}            → teacher updates own
 *  DELETE /api/office-hours/{id}            → teacher deletes own
 *
 * Note: there is intentionally no "admin edits any teacher's hours" path —
 * office hours are personal scheduling info and only the teacher should
 * change them. If that's ever needed later, the service-level guard can
 * be relaxed for ADMIN callers.
 */
@RestController
@RequestMapping("/api/office-hours")
public class OfficeHourController {

    private final OfficeHourService officeHourService;
    private final UserRepository    userRepository;

    public OfficeHourController(OfficeHourService officeHourService, UserRepository userRepository) {
        this.officeHourService = officeHourService;
        this.userRepository = userRepository;
    }


    @GetMapping("/teacher/{teacherId}")
    public ResponseEntity<?> listForTeacher(@PathVariable Integer teacherId) {
        try {
            return ResponseEntity.ok(officeHourService.listForTeacher(teacherId));
        } catch (IllegalArgumentException e) {
            return ResponseEntity.badRequest().body(Map.of("error", e.getMessage()));
        }
    }

    @GetMapping("/me")
    @PreAuthorize("hasAuthority('TEACHER')")
    public ResponseEntity<?> listMine(@AuthenticationPrincipal UserDetails principal) {
        try {
            return ResponseEntity.ok(officeHourService.listForTeacher(resolveId(principal)));
        } catch (IllegalArgumentException e) {
            return ResponseEntity.badRequest().body(Map.of("error", e.getMessage()));
        }
    }

    @PostMapping
    @PreAuthorize("hasAuthority('TEACHER')")
    public ResponseEntity<?> create(@RequestBody Map<String, Object> body,
                                    @AuthenticationPrincipal UserDetails principal) {
        try {
            return ResponseEntity.status(201).body(
                    officeHourService.create(resolveId(principal), body));
        } catch (IllegalArgumentException e) {
            return ResponseEntity.badRequest().body(Map.of("error", e.getMessage()));
        }
    }

    @PutMapping("/{id}")
    @PreAuthorize("hasAuthority('TEACHER')")
    public ResponseEntity<?> update(@PathVariable Integer id,
                                    @RequestBody Map<String, Object> body,
                                    @AuthenticationPrincipal UserDetails principal) {
        try {
            return ResponseEntity.ok(
                    officeHourService.update(resolveId(principal), id, body));
        } catch (IllegalArgumentException e) {
            return ResponseEntity.badRequest().body(Map.of("error", e.getMessage()));
        }
    }

    @DeleteMapping("/{id}")
    @PreAuthorize("hasAuthority('TEACHER')")
    public ResponseEntity<?> delete(@PathVariable Integer id,
                                    @AuthenticationPrincipal UserDetails principal) {
        try {
            officeHourService.delete(resolveId(principal), id);
            return ResponseEntity.ok(Map.of("ok", true));
        } catch (IllegalArgumentException e) {
            return ResponseEntity.badRequest().body(Map.of("error", e.getMessage()));
        }
    }

    private Integer resolveId(UserDetails p) {
        return userRepository.findByUsername(p.getUsername())
                .map(User::getUserId)
                .orElseThrow(() -> new RuntimeException("User not found"));
    }
}
