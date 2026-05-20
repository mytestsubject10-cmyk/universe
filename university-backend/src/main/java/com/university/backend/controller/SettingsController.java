package com.university.backend.controller;

import com.university.backend.entity.User;
import com.university.backend.repository.UserRepository;
import com.university.backend.service.SettingsService;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.core.userdetails.UserDetails;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.multipart.MultipartFile;

import java.util.Map;

/**
 * Endpoints powering the user-facing Settings page.
 *
 *  GET    /api/settings/preferences          → current toggles
 *  PUT    /api/settings/preferences          → save toggles
 *  PUT    /api/settings/profile              → update name + email
 *  POST   /api/settings/change-password      → change password
 *  POST   /api/settings/avatar               → upload profile picture
 *  DELETE /api/settings/avatar               → remove profile picture
 *
 * All endpoints operate on the *currently authenticated* user — admins do
 * not edit other users from here (that lives in the admin Users page).
 */
@RestController
@RequestMapping("/api/settings")
public class SettingsController {

    private final SettingsService settingsService;
    private final UserRepository  userRepository;

    public SettingsController(SettingsService settingsService, UserRepository userRepository) {
        this.settingsService = settingsService;
        this.userRepository = userRepository;
    }


    @GetMapping("/preferences")
    public ResponseEntity<?> getPreferences(@AuthenticationPrincipal UserDetails principal) {
        return ResponseEntity.ok(settingsService.getOrCreatePreferences(resolveId(principal)));
    }

    @PutMapping("/preferences")
    public ResponseEntity<?> updatePreferences(@RequestBody Map<String, Object> body,
                                               @AuthenticationPrincipal UserDetails principal) {
        return ResponseEntity.ok(settingsService.updatePreferences(resolveId(principal), body));
    }

    @PutMapping("/profile")
    public ResponseEntity<?> updateProfile(@RequestBody Map<String, String> body,
                                           @AuthenticationPrincipal UserDetails principal) {
        try {
            return ResponseEntity.ok(settingsService.updateProfile(
                    resolveId(principal),
                    body.get("full_name"),
                    body.get("email")));
        } catch (IllegalArgumentException e) {
            return ResponseEntity.badRequest().body(Map.of("error", e.getMessage()));
        }
    }

    @PostMapping("/change-password")
    public ResponseEntity<?> changePassword(@RequestBody Map<String, String> body,
                                            @AuthenticationPrincipal UserDetails principal) {
        try {
            settingsService.changePassword(
                    resolveId(principal),
                    body.get("current_password"),
                    body.get("new_password"));
            return ResponseEntity.ok(Map.of("message", "Password updated."));
        } catch (IllegalArgumentException e) {
            return ResponseEntity.badRequest().body(Map.of("error", e.getMessage()));
        }
    }

    /**
     * Upload a new profile picture. Replaces any existing one (the old file
     * is deleted from disk so we don't accumulate orphaned avatars).
     *
     * Returns: { profile_image_url: "/uploads/avatars/..." }
     */
    @PostMapping("/avatar")
    public ResponseEntity<?> uploadAvatar(@RequestPart("file") MultipartFile file,
                                          @AuthenticationPrincipal UserDetails principal) {
        try {
            String url = settingsService.uploadAvatar(resolveId(principal), file);
            return ResponseEntity.ok(Map.of("profile_image_url", url));
        } catch (IllegalArgumentException e) {
            return ResponseEntity.badRequest().body(Map.of("error", e.getMessage()));
        }
    }

    @DeleteMapping("/avatar")
    public ResponseEntity<?> removeAvatar(@AuthenticationPrincipal UserDetails principal) {
        settingsService.removeAvatar(resolveId(principal));
        return ResponseEntity.ok(Map.of("profile_image_url", (String) null));
    }

    private Integer resolveId(UserDetails p) {
        return userRepository.findByUsername(p.getUsername())
                .map(User::getUserId)
                .orElseThrow(() -> new RuntimeException("User not found"));
    }
}
