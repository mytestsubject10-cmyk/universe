package com.university.backend.controller;

import com.university.backend.entity.User;
import com.university.backend.enums.UserRole;
import com.university.backend.repository.UserRepository;
import com.university.backend.service.ClubService;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.core.userdetails.UserDetails;
import org.springframework.web.bind.annotation.*;

import java.util.Map;

/**
 * Clubs API
 *
 *  GET    /api/clubs              — list all (any logged-in user)
 *  GET    /api/clubs/my           — clubs the current user leads or belongs to
 *  GET    /api/clubs/{id}         — club detail incl. members
 *  POST   /api/clubs/{id}/join    — STUDENT joins
 *  DELETE /api/clubs/{id}/join    — STUDENT leaves
 *
 *  Admin-only:
 *  POST   /api/clubs              — create (optionally assigns leader)
 *  PUT    /api/clubs/{id}         — update name/desc/leader
 *  DELETE /api/clubs/{id}         — soft-delete
 */
@RestController
@RequestMapping("/api/clubs")
public class ClubController {

    private final ClubService    clubService;
    private final UserRepository userRepository;

    public ClubController(ClubService clubService, UserRepository userRepository) {
        this.clubService = clubService;
        this.userRepository = userRepository;
    }


    private User me(UserDetails principal) {
        return userRepository.findByUsername(principal.getUsername())
                .orElseThrow(() -> new RuntimeException("User not found"));
    }

    // ── Read ────────────────────────────────────────────────────────────

    @GetMapping
    public ResponseEntity<?> list(@AuthenticationPrincipal UserDetails principal) {
        User u = me(principal);
        return ResponseEntity.ok(clubService.listAll(u.getUserId()));
    }

    @GetMapping("/{id}")
    public ResponseEntity<?> detail(@PathVariable Integer id,
                                    @AuthenticationPrincipal UserDetails principal) {
        try {
            return ResponseEntity.ok(clubService.getOne(id, me(principal).getUserId()));
        } catch (RuntimeException e) {
            return ResponseEntity.status(404).body(Map.of("error", e.getMessage()));
        }
    }

    @GetMapping("/my")
    public ResponseEntity<?> mine(@AuthenticationPrincipal UserDetails principal) {
        User u = me(principal);
        return ResponseEntity.ok(Map.of(
                "leading", clubService.myLedClubs(u.getUserId()),
                "member_of_ids", clubService.clubIdsForUser(u.getUserId())
        ));
    }

    // ── Membership self-service ─────────────────────────────────────────

    @PostMapping("/{id}/join")
    public ResponseEntity<?> join(@PathVariable Integer id,
                                  @AuthenticationPrincipal UserDetails principal) {
        User u = me(principal);
        if (u.getRole() != UserRole.STUDENT) {
            return ResponseEntity.status(403).body(Map.of("error", "Only students can join clubs"));
        }
        try {
            clubService.join(id, u.getUserId());
            return ResponseEntity.ok(Map.of("ok", true));
        } catch (RuntimeException e) {
            return ResponseEntity.badRequest().body(Map.of("error", e.getMessage()));
        }
    }

    @DeleteMapping("/{id}/join")
    public ResponseEntity<?> leave(@PathVariable Integer id,
                                   @AuthenticationPrincipal UserDetails principal) {
        User u = me(principal);
        if (u.getRole() != UserRole.STUDENT) {
            return ResponseEntity.status(403).body(Map.of("error", "Only students can leave clubs"));
        }
        clubService.leave(id, u.getUserId());
        return ResponseEntity.ok(Map.of("ok", true));
    }

    // ── Admin CRUD ──────────────────────────────────────────────────────

    @PostMapping
    public ResponseEntity<?> create(@AuthenticationPrincipal UserDetails principal,
                                    @RequestBody Map<String, Object> body) {
        User u = me(principal);
        if (u.getRole() != UserRole.ADMIN) {
            return ResponseEntity.status(403).body(Map.of("error", "Admin only"));
        }
        try {
            String name        = (String) body.get("name");
            String description = (String) body.get("description");
            Integer leaderId   = body.get("leader_user_id") instanceof Number n
                    ? n.intValue() : null;
            return ResponseEntity.status(201).body(
                    clubService.create(name, description, leaderId));
        } catch (RuntimeException e) {
            return ResponseEntity.badRequest().body(Map.of("error", e.getMessage()));
        }
    }

    @PutMapping("/{id}")
    public ResponseEntity<?> update(@PathVariable Integer id,
                                    @AuthenticationPrincipal UserDetails principal,
                                    @RequestBody Map<String, Object> body) {
        User u = me(principal);
        if (u.getRole() != UserRole.ADMIN) {
            return ResponseEntity.status(403).body(Map.of("error", "Admin only"));
        }
        try {
            return ResponseEntity.ok(clubService.update(id, body));
        } catch (RuntimeException e) {
            return ResponseEntity.badRequest().body(Map.of("error", e.getMessage()));
        }
    }

    @DeleteMapping("/{id}")
    public ResponseEntity<?> delete(@PathVariable Integer id,
                                    @AuthenticationPrincipal UserDetails principal) {
        User u = me(principal);
        if (u.getRole() != UserRole.ADMIN) {
            return ResponseEntity.status(403).body(Map.of("error", "Admin only"));
        }
        try {
            clubService.softDelete(id, u.getUserId());
            return ResponseEntity.ok(Map.of("ok", true));
        } catch (RuntimeException e) {
            return ResponseEntity.badRequest().body(Map.of("error", e.getMessage()));
        }
    }
}
