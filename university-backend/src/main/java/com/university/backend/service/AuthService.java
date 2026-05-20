package com.university.backend.service;

import com.university.backend.config.JwtService;
import com.university.backend.dto.request.LoginRequest;
import com.university.backend.dto.request.RegisterRequest;
import com.university.backend.dto.request.VerifyStudentIdRequest;
import com.university.backend.entity.PasswordReset;
import com.university.backend.entity.StudentProfile;
import com.university.backend.entity.User;
import com.university.backend.enums.UserRole;
import com.university.backend.repository.PasswordResetRepository;
import com.university.backend.repository.StudentProfileRepository;
import com.university.backend.repository.UserRepository;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.security.authentication.*;
import org.springframework.security.core.userdetails.UserDetails;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.security.SecureRandom;
import java.time.LocalDateTime;
import java.util.*;

@Service
public class AuthService {

    private final UserRepository           userRepository;
    private final StudentProfileRepository studentProfileRepository;
    private final PasswordResetRepository  passwordResetRepository;
    private final JwtService               jwtService;
    private final BCryptPasswordEncoder    passwordEncoder;
    private final AuthenticationManager    authenticationManager;
    private final CustomUserDetailsService userDetailsService;
    private final EmailService             emailService;
    private final SignedUrlService         signedUrlService;

    public AuthService(UserRepository userRepository, StudentProfileRepository studentProfileRepository, PasswordResetRepository passwordResetRepository, JwtService jwtService, BCryptPasswordEncoder passwordEncoder, AuthenticationManager authenticationManager, CustomUserDetailsService userDetailsService, EmailService emailService, SignedUrlService signedUrlService) {
        this.userRepository = userRepository;
        this.studentProfileRepository = studentProfileRepository;
        this.passwordResetRepository = passwordResetRepository;
        this.jwtService = jwtService;
        this.passwordEncoder = passwordEncoder;
        this.authenticationManager = authenticationManager;
        this.userDetailsService = userDetailsService;
        this.emailService = emailService;
        this.signedUrlService = signedUrlService;
    }


    /** URL the reset email links to. The token is appended as ?token=... */
    @Value("${app.frontend.reset-password-url:http://localhost:5173/reset-password}")
    private String frontendResetUrl;

    /** Maximum reset-request attempts allowed per user per hour. */
    private static final int  MAX_REQUESTS_PER_HOUR = 5;
    /** How long a reset token is valid. 30 minutes is a reasonable default. */
    private static final long RESET_TOKEN_VALID_MINUTES = 30;

    private static final SecureRandom RANDOM = new SecureRandom();

    /**
     * Step 1: validate username + password.
     * Returns camelCase keys matching what the frontend JS expects.
     */
    public Map<String, Object> loginStepOne(LoginRequest request) {
        authenticationManager.authenticate(
            new UsernamePasswordAuthenticationToken(request.getUsername(), request.getPassword())
        );

        User user = userRepository.findByUsername(request.getUsername())
            .orElseThrow(() -> new RuntimeException("User not found"));

        if (!user.isActive()) {
            throw new RuntimeException("Account is deactivated. Contact your administrator.");
        }

        UserDetails userDetails = userDetailsService.loadUserByUsername(user.getUsername());
        String role = user.getRole().name();

        Map<String, Object> response = new LinkedHashMap<>();
        // camelCase keys — must match frontend finalizeLogin() and handleStep2()
        response.put("role",     role);
        response.put("userId",   user.getUserId());
        response.put("username", user.getUsername());
        response.put("fullName", user.getFullName());
        response.put("email",    user.getEmail() != null ? user.getEmail() : "");
        // Profile image is included so the sidebar avatar can render the
        // uploaded picture immediately after login (instead of just initials)
        // without an extra round-trip to fetch the user record. We sign the
        // URL manually here because the response is built before Spring's
        // SecurityContextHolder knows about this user, so the global
        // UploadUrlSigningAdvice can't identify them.
        response.put("profileImageUrl",
                signedUrlForUser(user.getProfileImageUrl(), user.getUserId()));

        if (user.getRole() == UserRole.STUDENT) {
            String pendingToken = jwtService.generatePendingToken(userDetails, role);
            response.put("requiresStudentId", true);
            response.put("pendingToken",      pendingToken);
        } else {
            String fullToken = jwtService.generateToken(userDetails, role);
            response.put("requiresStudentId", false);
            response.put("token",             fullToken);
        }

        return response;
    }

    /**
     * Step 2 (students only): verify physical card ID.
     * Returns camelCase keys matching finalizeLogin() in login.html.
     */
    public Map<String, Object> verifyStudentId(VerifyStudentIdRequest request) {
        String username = jwtService.extractUsername(request.getPendingToken());
        if (username == null || !jwtService.isPendingToken(request.getPendingToken())) {
            throw new RuntimeException("Invalid or expired verification token.");
        }

        User user = userRepository.findByUsername(username)
            .orElseThrow(() -> new RuntimeException("User not found"));

        if (user.getRole() != UserRole.STUDENT) {
            throw new RuntimeException("Student ID verification is for students only.");
        }

        StudentProfile profile = studentProfileRepository.findByUserUserId(user.getUserId())
            .orElseThrow(() -> new RuntimeException("Student profile not found."));

        String cardId = request.getStudentIdNumber().trim();
        // Case-insensitive on purpose: the system stores some IDs as
        // "STU-2024-0001" but a student typing "stu-2024-0001" should still
        // get in. The reset flow does the same — keep both ends consistent.
        if (profile.getStudentIdNumber() == null ||
            !profile.getStudentIdNumber().equalsIgnoreCase(cardId)) {
            throw new RuntimeException("Student card ID does not match. Please check your university card.");
        }

        UserDetails userDetails = userDetailsService.loadUserByUsername(username);
        String fullToken = jwtService.generateToken(userDetails, user.getRole().name());

        Map<String, Object> response = new LinkedHashMap<>();
        response.put("token",    fullToken);
        response.put("role",     user.getRole().name());
        response.put("userId",   user.getUserId());
        response.put("username", user.getUsername());
        response.put("fullName", user.getFullName());
        response.put("email",    user.getEmail() != null ? user.getEmail() : "");
        response.put("profileImageUrl",
                signedUrlForUser(user.getProfileImageUrl(), user.getUserId()));
        return response;
    }

    /**
     * Sign an avatar URL for a specific user. Used in login responses, where
     * Spring's SecurityContextHolder doesn't yet know the user so the global
     * UploadUrlSigningAdvice can't sign automatically. Returns null/empty
     * values unchanged.
     *
     * TTL is 24h because the frontend caches the login response into a
     * session blob that's reused across page navigations. A 10-minute
     * signature would 404 the sidebar avatar after the user keeps the tab
     * open past lunch. Other responses get the default short TTL via the
     * advice; this longer one is specifically for cached login state.
     */
    private String signedUrlForUser(String storedUrl, Integer userId) {
        if (storedUrl == null || storedUrl.isBlank() || userId == null) return storedUrl;
        if (!storedUrl.startsWith("/uploads/")) return storedUrl;
        long oneDayMs = 24L * 60 * 60 * 1000;
        return signedUrlService.sign(storedUrl, userId, oneDayMs);
    }

    public Map<String, Object> register(RegisterRequest request) {
        if (userRepository.findByUsername(request.getUsername()).isPresent()) {
            throw new RuntimeException("Username already exists.");
        }
        // Normalise email before both the duplicate check AND storage. Without
        // this, "John@uni.edu" and "john@uni.edu" register as two separate
        // accounts AND the second registration silently breaks the first
        // user's password reset (because findByEmail on lowercase no longer
        // finds them). Always store and look up emails as lowercase.
        String normalisedEmail = request.getEmail() == null
                ? null
                : request.getEmail().trim().toLowerCase();
        if (normalisedEmail != null
                && userRepository.findByEmail(normalisedEmail).isPresent()) {
            throw new RuntimeException("Email already registered.");
        }

        UserRole role;
        try {
            role = UserRole.valueOf(request.getRole().toUpperCase());
        } catch (IllegalArgumentException e) {
            throw new RuntimeException("Invalid role. Must be ADMIN, TEACHER, STUDENT, or DEVELOPER.");
        }

        User user = new User();
        user.setUsername(request.getUsername());
        user.setEmail(normalisedEmail);
        user.setFullName(request.getFullName());
        user.setPasswordHash(passwordEncoder.encode(request.getPassword()));
        user.setRole(role);
        user.setActive(true);
        userRepository.save(user);

        return Map.of(
            "userId",   user.getUserId(),
            "username", user.getUsername(),
            "role",     user.getRole().name()
        );
    }

    /**
     * Step 1 of the two-step reset flow: the user types their email and
     * we tell the frontend whether the account exists and whether it
     * additionally needs a student ID before we'll send the link.
     *
     * Returns a map with these keys:
     *   - exists       (boolean) — true iff a user with that email exists
     *   - requiresId   (boolean) — true iff the user is a STUDENT
     *
     * Errors: throws "No account is registered with that email." when
     * the email is unknown, so the controller can return a proper 400.
     */
    @Transactional(readOnly = true)
    public Map<String, Object> lookupForReset(String email) {
        if (email == null || email.isBlank()) {
            throw new RuntimeException("Email is required.");
        }
        // We always look up emails as lowercase. Registration, profile-update,
        // and admin-update now all normalise on write (see AuthService.register,
        // AdminService.updateUser, SettingsService.updateProfile), so any new
        // user can be found here. NOTE: any pre-existing rows in the users
        // table with mixed-case emails would not be findable — if that ever
        // matters, run `UPDATE users SET email = LOWER(email)` as a one-shot
        // data migration. The current sample data is all lowercase already.
        User u = userRepository.findByEmail(email.trim().toLowerCase())
                .orElseThrow(() -> new RuntimeException(
                    "No account is registered with that email. "
                  + "Please check the address and try again."));

        if (!u.isActive()) {
            throw new RuntimeException(
                "This account is currently inactive. Please contact an administrator.");
        }

        boolean requiresId = (u.getRole() == UserRole.STUDENT);
        Map<String, Object> result = new java.util.LinkedHashMap<>();
        result.put("exists",     true);
        result.put("requiresId", requiresId);
        return result;
    }

    /**
     * Self-serve password reset request.
     *
     * For students, both `email` AND `studentIdNumber` are required and must
     * match the same user. For teachers and admins, only `email` is required.
     *
     * For internal university use, we surface explicit errors when the email
     * or student ID doesn't match — clearer feedback for legit users (who
     * commonly typo their email) outweighs the email-enumeration concern.
     * The pool of users is small and known; an attacker who can guess
     * usernames probably already knows the email format.
     *
     * @param email             user's email (required)
     * @param studentIdNumber   student card number, required iff role==STUDENT
     */
    @Transactional
    public void requestPasswordReset(String email, String studentIdNumber) {
        if (email == null || email.isBlank()) {
            throw new RuntimeException("Email is required.");
        }

        // Normalise like the lookup endpoint does. Without this, a user whose
        // stored email has any uppercase letters could pass step 1 (which
        // lowercases) and then fail step 2 (which used to only trim).
        String normalisedEmail = email.trim().toLowerCase();
        Optional<User> opt = userRepository.findByEmail(normalisedEmail);
        if (opt.isEmpty()) {
            throw new RuntimeException(
                "No account is registered with that email. Please check the address and try again.");
        }
        User u = opt.get();

        // Rate limit BEFORE doing anything heavier. Indexed COUNT against
        // password_resets, not a full table scan + Java-side filter.
        long recentCount = passwordResetRepository.countRecentByUser(
                u.getUserId(), LocalDateTime.now().minusHours(1));
        if (recentCount >= MAX_REQUESTS_PER_HOUR) {
            throw new RuntimeException(
                "Too many reset attempts. Please wait an hour before trying again.");
        }

        // Identity check: students must also prove they know their ID number.
        if (u.getRole() == UserRole.STUDENT) {
            if (studentIdNumber == null || studentIdNumber.isBlank()) {
                throw new RuntimeException(
                    "Student ID number is required to reset a student account password.");
            }
            Optional<StudentProfile> sp = studentProfileRepository.findByUserUserId(u.getUserId());
            if (sp.isEmpty()
                    || sp.get().getStudentIdNumber() == null
                    || !sp.get().getStudentIdNumber().equalsIgnoreCase(studentIdNumber.trim())) {
                throw new RuntimeException(
                    "The student ID number does not match this account.");
            }
        }

        issueResetEmail(u, /* adminInitiated = */ false);
        // Best-effort housekeeping: prune used-and-old rows + anything older
        // than the hard cutoff. Runs after the email is sent so an exception
        // here can't block the actual reset, and the per-request cost stays
        // O(matched rows) thanks to the WHERE clause.
        cleanupOldResetRows();
    }

    /**
     * Drop password-reset rows that are no longer useful:
     *   - used rows older than 7 days (no support value, just bloat)
     *   - any row older than 30 days (expired AND past the support window)
     *
     * Called opportunistically from request paths instead of a scheduler so
     * we don't add a Spring scheduler dependency just for this. If the app
     * sees no traffic for a month the table won't shrink — that's fine,
     * because at zero traffic there's also nothing to be slow.
     */
    private void cleanupOldResetRows() {
        try {
            LocalDateTime usedCutoff = LocalDateTime.now().minusDays(7);
            LocalDateTime hardCutoff = LocalDateTime.now().minusDays(30);
            passwordResetRepository.deleteOldRows(usedCutoff, hardCutoff);
        } catch (Exception ignore) {
            // Cleanup is best-effort. If the DB hiccups here, the user still
            // got their reset email — they don't care that we couldn't clean.
        }
    }

    /**
     * Admin-initiated password reset. Skips the email/student-ID identity
     * check (the admin has already authenticated) and skips the rate limit.
     * Produces the same single-use token + email as the self-serve flow,
     * so the end user's experience after this is identical.
     */
    @Transactional
    public void requestPasswordResetByAdmin(Integer userId) {
        User u = userRepository.findById(userId)
                .orElseThrow(() -> new RuntimeException("User not found: " + userId));
        if (!u.isActive()) {
            throw new RuntimeException("Cannot reset password for an inactive user.");
        }
        issueResetEmail(u, /* adminInitiated = */ true);
    }

    /** Shared "generate token + persist + email" path. */
    private void issueResetEmail(User u, boolean adminInitiated) {
        byte[] bytes = new byte[32];
        RANDOM.nextBytes(bytes);
        String token = Base64.getUrlEncoder().withoutPadding().encodeToString(bytes);

        PasswordReset reset = new PasswordReset();
        reset.setUser(u);
        reset.setToken(token);
        reset.setCreatedAt(LocalDateTime.now());
        reset.setExpiresAt(LocalDateTime.now().plusMinutes(RESET_TOKEN_VALID_MINUTES));
        reset.setUsed(false);
        passwordResetRepository.save(reset);

        String link    = frontendResetUrl + "?token=" + token;
        String subject = adminInitiated
                ? "An administrator has reset your password"
                : "Reset your UniVerse password";
        String html  = buildResetEmailHtml(u, link, adminInitiated);
        String plain = buildResetEmailPlain(u, link, adminInitiated);
        emailService.sendHtml(u.getEmail(), subject, html, plain);
    }

    /**
     * Step 2: confirm the reset.
     *
     * Token must match. The email field must match the user the token
     * was issued for. For students, the student ID number must also match.
     * Three factors total for students; two for everyone else.
     */
    @Transactional
    public void confirmPasswordReset(String token,
                                     String newPassword,
                                     String email,
                                     String studentIdNumber) {
        if (token == null || token.isBlank()) {
            throw new RuntimeException("Reset token is required.");
        }
        if (newPassword == null || newPassword.length() < 8) {
            throw new RuntimeException("New password must be at least 8 characters.");
        }
        if (email == null || email.isBlank()) {
            throw new RuntimeException("Please confirm the email this link was sent to.");
        }

        PasswordReset reset = passwordResetRepository.findByTokenAndUsedFalse(token)
                .orElseThrow(() -> new RuntimeException("Reset link is invalid or already used."));

        if (reset.getExpiresAt() != null && reset.getExpiresAt().isBefore(LocalDateTime.now())) {
            throw new RuntimeException("Reset link has expired. Please request a new one.");
        }

        User user = reset.getUser();
        if (user == null) {
            throw new RuntimeException("Reset link is not associated with any user.");
        }

        // Identity check #1: email must match the recipient (case-insensitive).
        if (user.getEmail() == null
                || !user.getEmail().equalsIgnoreCase(email.trim())) {
            throw new RuntimeException("The information you provided does not match this reset link.");
        }

        // Identity check #2 (students only): student ID must match.
        if (user.getRole() == UserRole.STUDENT) {
            if (studentIdNumber == null || studentIdNumber.isBlank()) {
                throw new RuntimeException("Student ID number is required to reset your password.");
            }
            Optional<StudentProfile> sp = studentProfileRepository.findByUserUserId(user.getUserId());
            if (sp.isEmpty()
                    || sp.get().getStudentIdNumber() == null
                    || !sp.get().getStudentIdNumber().equalsIgnoreCase(studentIdNumber.trim())) {
                throw new RuntimeException("The information you provided does not match this reset link.");
            }
        }

        // All checks passed — set the new password and burn the token.
        user.setPasswordHash(passwordEncoder.encode(newPassword));
        userRepository.save(user);

        reset.setUsed(true);
        passwordResetRepository.save(reset);
    }

    // ───────────────────────────────────────────────────────────────────────
    // Email body builders
    // ───────────────────────────────────────────────────────────────────────

    private String buildResetEmailPlain(User u, String link, boolean adminInitiated) {
        String name = u.getFullName() != null ? u.getFullName() : u.getUsername();
        StringBuilder b = new StringBuilder();
        b.append("Hi ").append(name).append(",\n\n");
        if (adminInitiated) {
            b.append("An administrator has initiated a password reset for your\n");
            b.append("UniVerse account. To choose a new password, open the link\n");
            b.append("below within ").append(RESET_TOKEN_VALID_MINUTES).append(" minutes:\n\n");
        } else {
            b.append("We received a request to reset the password for your UniVerse\n");
            b.append("account. To choose a new password, open the link below within\n");
            b.append(RESET_TOKEN_VALID_MINUTES).append(" minutes:\n\n");
        }
        b.append(link).append("\n\n");
        b.append("On the reset page you'll need to confirm your email");
        if (u.getRole() == UserRole.STUDENT) {
            b.append(" and student ID number");
        }
        b.append(" before setting a new password.\n\n");
        if (!adminInitiated) {
            b.append("If you didn't request this, no action is needed — your password\n");
            b.append("won't change unless you complete the form on the reset page.\n\n");
        }
        b.append("— UniVerse System\n");
        b.append("This is an automated message; please don't reply.\n");
        return b.toString();
    }

    private String buildResetEmailHtml(User u, String link, boolean adminInitiated) {
        String name = u.getFullName() != null ? u.getFullName() : u.getUsername();
        String esc  = htmlEscape(name);
        String intro = adminInitiated
                ? "An administrator has initiated a password reset for your UniVerse account."
                : "We received a request to reset the password for your UniVerse account.";
        String identityNote = (u.getRole() == UserRole.STUDENT)
                ? "On the reset page you'll need to confirm your <b>email</b> and "
                  + "<b>student ID number</b> before setting a new password."
                : "On the reset page you'll need to confirm your <b>email</b> before "
                  + "setting a new password.";
        String didntRequestNote = adminInitiated ? "" :
                "<p style=\"color:#777;font-size:13px;line-height:1.5;margin:24px 0 0;\">"
              + "If you didn't request this, no action is needed — your password "
              + "won't change unless you complete the form on the reset page."
              + "</p>";

        return ""
            + "<!DOCTYPE html>"
            + "<html><head><meta charset=\"UTF-8\"></head>"
            + "<body style=\"margin:0;padding:0;background:#f4f1f3;"
            +   "font-family:-apple-system,BlinkMacSystemFont,'Segoe UI',Roboto,sans-serif;\">"
            + "<table width=\"100%\" cellpadding=\"0\" cellspacing=\"0\" border=\"0\">"
            +   "<tr><td align=\"center\" style=\"padding:40px 12px;\">"
            +     "<table width=\"560\" cellpadding=\"0\" cellspacing=\"0\" border=\"0\""
            +       " style=\"max-width:560px;background:#ffffff;border-radius:14px;"
            +       "overflow:hidden;box-shadow:0 4px 24px rgba(0,0,0,0.05);\">"
                  // ─── Header band ───
            +     "<tr><td style=\"background:#761C39;padding:28px 32px;\">"
            +       "<div style=\"color:#ffffff;font-size:22px;font-weight:600;"
            +         "letter-spacing:0.3px;\">UniVerse</div>"
            +       "<div style=\"color:#f3d8e1;font-size:13px;margin-top:4px;\">"
            +         "Password reset"
            +       "</div>"
            +     "</td></tr>"
                  // ─── Body ───
            +     "<tr><td style=\"padding:32px;\">"
            +       "<p style=\"font-size:16px;color:#222;margin:0 0 14px;\">Hi " + esc + ",</p>"
            +       "<p style=\"font-size:15px;color:#444;line-height:1.6;margin:0 0 20px;\">"
            +         intro + " To choose a new password, click the button below within "
            +         "<b>" + RESET_TOKEN_VALID_MINUTES + " minutes</b>."
            +       "</p>"
                    // ─── CTA Button ───
            +       "<table cellpadding=\"0\" cellspacing=\"0\" border=\"0\""
            +         " style=\"margin:6px auto 24px;\">"
            +       "<tr><td align=\"center\" style=\"border-radius:10px;background:#761C39;\">"
            +         "<a href=\"" + link + "\""
            +           " style=\"display:inline-block;padding:14px 32px;color:#ffffff;"
            +           "text-decoration:none;font-size:15px;font-weight:600;"
            +           "border-radius:10px;\">Choose new password</a>"
            +       "</td></tr>"
            +     "</table>"
                    // ─── Identity note ───
            +     "<p style=\"font-size:14px;color:#444;line-height:1.6;margin:0 0 14px;\">"
            +       identityNote
            +     "</p>"
                    // ─── Plain link fallback ───
            +     "<p style=\"font-size:13px;color:#888;line-height:1.5;margin:18px 0 0;"
            +       "padding-top:18px;border-top:1px solid #eee;\">"
            +       "If the button doesn't work, copy and paste this URL into your browser:<br>"
            +       "<span style=\"color:#761C39;word-break:break-all;\">" + link + "</span>"
            +     "</p>"
            +     didntRequestNote
            +   "</td></tr>"
                  // ─── Footer ───
            +     "<tr><td style=\"background:#fafafa;padding:18px 32px;text-align:center;"
            +       "font-size:12px;color:#999;\">"
            +       "This is an automated message from UniVerse — please don't reply."
            +     "</td></tr>"
            + "</table></td></tr></table>"
            + "</body></html>";
    }

    private static String htmlEscape(String s) {
        if (s == null) return "";
        return s.replace("&","&amp;")
                .replace("<","&lt;")
                .replace(">","&gt;")
                .replace("\"","&quot;");
    }
}
