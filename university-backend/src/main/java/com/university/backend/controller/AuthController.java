package com.university.backend.controller;

import com.university.backend.dto.request.LoginRequest;
import com.university.backend.dto.request.RegisterRequest;
import com.university.backend.dto.request.VerifyStudentIdRequest;
import com.university.backend.service.AuthService;
import jakarta.validation.Valid;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.*;

import java.util.Map;

@RestController
@RequestMapping("/api/auth")
public class AuthController {

    private final AuthService authService;

    public AuthController(AuthService authService) {
        this.authService = authService;
    }


    /** Step 1 — username + password */
    @PostMapping("/login")
    public ResponseEntity<?> login(@Valid @RequestBody LoginRequest request) {
        try {
            return ResponseEntity.ok(authService.loginStepOne(request));
        } catch (Exception e) {
            return ResponseEntity.status(401).body(Map.of("error", e.getMessage()));
        }
    }

    /** Step 2 — student card ID verification */
    @PostMapping("/verify-student-id")
    public ResponseEntity<?> verifyStudentId(@Valid @RequestBody VerifyStudentIdRequest request) {
        try {
            return ResponseEntity.ok(authService.verifyStudentId(request));
        } catch (Exception e) {
            return ResponseEntity.status(401).body(Map.of("error", e.getMessage()));
        }
    }

    /** Register — admin only */
    @PostMapping("/register")
    @PreAuthorize("hasAuthority('ADMIN')")
    public ResponseEntity<?> register(@Valid @RequestBody RegisterRequest request) {
        try {
            return ResponseEntity.ok(authService.register(request));
        } catch (Exception e) {
            return ResponseEntity.badRequest().body(Map.of("error", e.getMessage()));
        }
    }

    @PostMapping("/logout")
    public ResponseEntity<?> logout() {
        // JWT is stateless — client drops the token
        return ResponseEntity.ok(Map.of("ok", true));
    }

    /**
     * POST /api/auth/reset-password/lookup
     * Body: { email }
     *
     * Step 1 of the two-step UI flow. Returns:
     *   200 { exists: true, requiresId: true|false }   — account exists
     *   400 { error: "..." }                           — no such email, etc.
     *
     * The frontend uses `requiresId` to decide whether to show the student-ID
     * field before the actual reset request goes out.
     */
    @PostMapping("/reset-password/lookup")
    public ResponseEntity<?> resetPasswordLookup(@RequestBody Map<String, String> body) {
        String email = body.get("email");
        try {
            Map<String, Object> result = authService.lookupForReset(email);
            return ResponseEntity.ok(result);
        } catch (RuntimeException e) {
            String msg = e.getMessage() != null
                    ? e.getMessage()
                    : "Could not check that email.";
            return ResponseEntity.badRequest().body(Map.of("error", msg));
        }
    }

    /**
     * POST /api/auth/reset-password
     * Body: { email, student_id_number? }
     *   - email is always required.
     *   - student_id_number is required iff the user has STUDENT role.
     *
     * Returns explicit errors for unknown email, ID mismatch, rate limit,
     * and SMTP failures. Success means the email was actually accepted by
     * the SMTP server — no more "fake success" when nothing was sent.
     */
    @PostMapping("/reset-password")
    public ResponseEntity<?> resetPassword(@RequestBody Map<String, String> body) {
        String email = body.get("email");
        String idNum = body.get("student_id_number");
        if (email == null || email.isBlank()) {
            return ResponseEntity.badRequest().body(Map.of("error", "Email is required"));
        }
        try {
            authService.requestPasswordReset(email.trim().toLowerCase(), idNum);
            return ResponseEntity.ok(Map.of(
                "ok", true,
                "message", "A password reset link has been sent to your email. "
                         + "Check your inbox (and spam folder) — the link expires in 30 minutes."
            ));
        } catch (RuntimeException e) {
            String msg = e.getMessage() != null
                    ? e.getMessage()
                    : "Could not send reset email. Please try again later.";
            // Rate-limit gets a distinct status so the frontend can format it differently.
            if (msg.toLowerCase().contains("too many")) {
                return ResponseEntity.status(429).body(Map.of("error", msg));
            }
            return ResponseEntity.badRequest().body(Map.of("error", msg));
        }
    }

    /**
     * POST /api/auth/reset-password/confirm
     * Body: { token, new_password, email, student_id_number? }
     *   - All four fields are checked: token must exist and be unused/unexpired,
     *     email must match the user the token was issued to, and (for STUDENT
     *     users) student_id_number must match too.
     */
    @PostMapping("/reset-password/confirm")
    public ResponseEntity<?> confirmResetPassword(@RequestBody Map<String, String> body) {
        String token       = body.get("token");
        String newPassword = body.get("new_password");
        String email       = body.get("email");
        String idNum       = body.get("student_id_number");
        try {
            authService.confirmPasswordReset(token, newPassword, email, idNum);
            return ResponseEntity.ok(Map.of(
                "ok", true,
                "message", "Password updated. You can now log in with your new password."
            ));
        } catch (RuntimeException e) {
            return ResponseEntity.badRequest().body(Map.of("error", e.getMessage()));
        }
    }
}
