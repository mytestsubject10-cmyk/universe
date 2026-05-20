package com.university.backend.controller;

import com.university.backend.entity.User;
import com.university.backend.repository.UserRepository;
import com.university.backend.service.UserDirectoryService;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.core.userdetails.UserDetails;
import org.springframework.web.bind.annotation.*;

/**
 * Public, lightweight directory endpoints accessible to ANY authenticated user.
 * The service applies visibility rules — most importantly, DEVELOPER accounts
 * are hidden from non-admin callers.
 */
@RestController
@RequestMapping("/api/users")
public class UserDirectoryController {

    private final UserDirectoryService userDirectoryService;
    private final UserRepository userRepository;

    public UserDirectoryController(UserDirectoryService userDirectoryService, UserRepository userRepository) {
        this.userDirectoryService = userDirectoryService;
        this.userRepository = userRepository;
    }


    @GetMapping("/search")
    public ResponseEntity<?> search(@RequestParam(value = "q", required = false) String q,
                                    @RequestParam(value = "role", required = false) String role,
                                    @AuthenticationPrincipal UserDetails principal) {
        Integer callerId = resolveId(principal);
        return ResponseEntity.ok(userDirectoryService.search(q, role, callerId));
    }

    @GetMapping("/{userId}")
    public ResponseEntity<?> getPublicProfile(@PathVariable Integer userId,
                                              @AuthenticationPrincipal UserDetails principal) {
        Integer callerId = resolveId(principal);
        return ResponseEntity.ok(userDirectoryService.getPublicProfile(userId, callerId));
    }

    private Integer resolveId(UserDetails p) {
        return userRepository.findByUsername(p.getUsername())
            .map(User::getUserId)
            .orElseThrow(() -> new RuntimeException("User not found"));
    }
}
