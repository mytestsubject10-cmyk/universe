package com.university.backend.controller;

import com.university.backend.entity.User;
import com.university.backend.repository.UserRepository;
import com.university.backend.service.NotificationService;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.core.userdetails.UserDetails;
import org.springframework.web.bind.annotation.*;
import java.util.Map;

@RestController
@RequestMapping("/api/notifications")
public class NotificationController {

    private final NotificationService notificationService;
    private final UserRepository userRepository;

    public NotificationController(NotificationService notificationService, UserRepository userRepository) {
        this.notificationService = notificationService;
        this.userRepository = userRepository;
    }


    @GetMapping
    public ResponseEntity<?> getMy(@AuthenticationPrincipal UserDetails principal) {
        Integer uid = resolveId(principal);
        return ResponseEntity.ok(notificationService.getMy(uid));
    }

    @PutMapping("/{id}/read")
    public ResponseEntity<?> markRead(@PathVariable Integer id,
                                      @AuthenticationPrincipal UserDetails principal) {
        notificationService.markRead(id, resolveId(principal));
        return ResponseEntity.ok(Map.of("ok", true));
    }

    @PostMapping("/read-all")
    public ResponseEntity<?> markAllRead(@AuthenticationPrincipal UserDetails principal) {
        notificationService.markAllRead(resolveId(principal));
        return ResponseEntity.ok(Map.of("ok", true));
    }

    private Integer resolveId(UserDetails p) {
        return userRepository.findByUsername(p.getUsername())
                .map(User::getUserId)
                .orElseThrow(() -> new RuntimeException("User not found"));
    }
}
