package com.university.backend.service;

import com.university.backend.entity.User;
import com.university.backend.entity.UserPreference;
import com.university.backend.repository.UserPreferenceRepository;
import com.university.backend.repository.UserRepository;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.multipart.MultipartFile;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.nio.file.StandardCopyOption;
import java.time.LocalDateTime;
import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/**
 * Powers the Settings page: notification preferences, profile info,
 * password change, profile picture upload.
 */
@Service
public class SettingsService {

    private final UserRepository           userRepo;
    private final UserPreferenceRepository prefRepo;
    private final BCryptPasswordEncoder    encoder;

    public SettingsService(UserRepository userRepo, UserPreferenceRepository prefRepo, BCryptPasswordEncoder encoder) {
        this.userRepo = userRepo;
        this.prefRepo = prefRepo;
        this.encoder = encoder;
    }


    /** Image-only whitelist for avatars. SVG is intentionally excluded —
     *  it can carry inline scripts (FileController already serves SVG as
     *  attachment, but we'd rather not store it at all). */
    private static final Set<String> AVATAR_EXTS  = Set.of("png", "jpg", "jpeg", "gif", "webp");
    private static final Set<String> AVATAR_MIMES = Set.of(
            "image/png", "image/jpeg", "image/gif", "image/webp");
    private static final long MAX_AVATAR_BYTES = 5L * 1024 * 1024; // 5 MB

    // ─────────────────────────────────────────────────────────────
    //  PREFERENCES
    // ─────────────────────────────────────────────────────────────

    /** Returns the user's preferences, creating defaults if none exist yet. */
    @Transactional
    public Map<String, Object> getOrCreatePreferences(Integer userId) {
        UserPreference p = prefRepo.findById(userId).orElseGet(() -> {
            User u = userRepo.findById(userId)
                    .orElseThrow(() -> new RuntimeException("User not found"));
            UserPreference fresh = new UserPreference();
            fresh.setUser(u);
            fresh.setNotifEmail(true);
            fresh.setNotifPush(true);
            fresh.setDarkMode(false);
            fresh.setLanguage("fr");
            fresh.setUpdatedAt(LocalDateTime.now());
            return prefRepo.save(fresh);
        });
        return toDto(p);
    }

    /** Updates whichever fields the client sends; missing fields are left alone. */
    @Transactional
    public Map<String, Object> updatePreferences(Integer userId, Map<String, Object> body) {
        UserPreference p = prefRepo.findById(userId).orElseGet(() -> {
            User u = userRepo.findById(userId)
                    .orElseThrow(() -> new RuntimeException("User not found"));
            UserPreference fresh = new UserPreference();
            fresh.setUser(u);
            return fresh;
        });

        if (body.containsKey("notif_email")) p.setNotifEmail(asBool(body.get("notif_email")));
        if (body.containsKey("notif_push"))  p.setNotifPush(asBool(body.get("notif_push")));
        if (body.containsKey("dark_mode"))   p.setDarkMode(asBool(body.get("dark_mode")));
        if (body.containsKey("language")) {
            String lang = String.valueOf(body.get("language"));
            if (lang != null && !lang.isBlank()) p.setLanguage(lang.trim());
        }
        p.setUpdatedAt(LocalDateTime.now());
        prefRepo.save(p);
        return toDto(p);
    }

    private boolean asBool(Object v) {
        if (v instanceof Boolean b) return b;
        return v != null && Boolean.parseBoolean(String.valueOf(v));
    }

    private Map<String, Object> toDto(UserPreference p) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("user_id",     p.getUserId());
        m.put("notif_email", p.isNotifEmail());
        m.put("notif_push",  p.isNotifPush());
        m.put("dark_mode",   p.isDarkMode());
        m.put("language",    p.getLanguage());
        m.put("updated_at",  p.getUpdatedAt());
        return m;
    }

    // ─────────────────────────────────────────────────────────────
    //  PROFILE  (name + email)
    // ─────────────────────────────────────────────────────────────

    @Transactional
    public Map<String, Object> updateProfile(Integer userId, String fullName, String email) {
        if (fullName == null || fullName.isBlank()) {
            throw new IllegalArgumentException("Full name cannot be empty.");
        }
        if (email == null || email.isBlank() || !email.contains("@")) {
            throw new IllegalArgumentException("A valid email is required.");
        }

        User u = userRepo.findById(userId)
                .orElseThrow(() -> new RuntimeException("User not found"));

        // Same normalisation we use everywhere else — see AuthService.register.
        // Without this, "John@uni.edu" stays mixed-case and the password
        // reset flow (which lowercases before findByEmail) silently can't
        // find this user any more.
        String normalisedEmail = email.trim().toLowerCase();

        // Reject email collision with someone else.
        userRepo.findByEmail(normalisedEmail).ifPresent(other -> {
            if (!other.getUserId().equals(userId)) {
                throw new IllegalArgumentException("That email is already in use.");
            }
        });

        u.setFullName(fullName.trim());
        u.setEmail(normalisedEmail);
        u.setUpdatedAt(LocalDateTime.now());
        userRepo.save(u);

        Map<String, Object> m = new LinkedHashMap<>();
        m.put("user_id",   u.getUserId());
        m.put("full_name", u.getFullName());
        m.put("email",     u.getEmail());
        m.put("username",  u.getUsername());
        m.put("role",      u.getRole().name());
        return m;
    }

    // ─────────────────────────────────────────────────────────────
    //  PASSWORD CHANGE
    // ─────────────────────────────────────────────────────────────

    @Transactional
    public void changePassword(Integer userId, String currentPassword, String newPassword) {
        if (currentPassword == null || currentPassword.isBlank()) {
            throw new IllegalArgumentException("Current password is required.");
        }
        if (newPassword == null || newPassword.length() < 8) {
            throw new IllegalArgumentException("New password must be at least 8 characters.");
        }

        User u = userRepo.findById(userId)
                .orElseThrow(() -> new RuntimeException("User not found"));

        if (!encoder.matches(currentPassword, u.getPasswordHash())) {
            throw new IllegalArgumentException("Current password is incorrect.");
        }
        if (encoder.matches(newPassword, u.getPasswordHash())) {
            throw new IllegalArgumentException("New password must differ from the current one.");
        }

        u.setPasswordHash(encoder.encode(newPassword));
        u.setUpdatedAt(LocalDateTime.now());
        userRepo.save(u);
    }

    // ─────────────────────────────────────────────────────────────
    //  AVATAR
    // ─────────────────────────────────────────────────────────────

    /**
     * Validate + persist the new avatar under uploads/avatars/, update the
     * user row, and best-effort delete the previous file. Returns the new
     * public URL.
     */
    @Transactional
    public String uploadAvatar(Integer userId, MultipartFile file) {
        if (file == null || file.isEmpty()) {
            throw new IllegalArgumentException("No file uploaded.");
        }
        if (file.getSize() > MAX_AVATAR_BYTES) {
            throw new IllegalArgumentException("Image too large (max 5 MB).");
        }

        String original = file.getOriginalFilename();
        if (original == null || original.isBlank()) {
            throw new IllegalArgumentException("Missing filename.");
        }
        int dot = original.lastIndexOf('.');
        if (dot < 0 || dot == original.length() - 1) {
            throw new IllegalArgumentException("File must have an extension.");
        }
        String ext = original.substring(dot + 1).toLowerCase(Locale.ROOT);
        if (!AVATAR_EXTS.contains(ext)) {
            throw new IllegalArgumentException("Image type not allowed: ." + ext);
        }
        String mime = file.getContentType();
        if (mime == null || !AVATAR_MIMES.contains(mime.toLowerCase(Locale.ROOT))) {
            throw new IllegalArgumentException("Image MIME type not allowed: " + mime);
        }

        User u = userRepo.findById(userId)
                .orElseThrow(() -> new RuntimeException("User not found"));

        try {
            // userId-prefixed filename so each user has at most one current
            // avatar on disk; the timestamp suffix forces cache busting in
            // the browser when the image is replaced.
            String filename = "u" + userId + "_" + System.currentTimeMillis() + "." + ext;
            Path dir = Paths.get("uploads", "avatars");
            Files.createDirectories(dir);
            Path target = dir.resolve(filename);
            Files.copy(file.getInputStream(), target, StandardCopyOption.REPLACE_EXISTING);

            // Best-effort cleanup of the previous avatar. Failing to delete
            // is not fatal — the new URL is what matters.
            String previous = u.getProfileImageUrl();
            if (previous != null && previous.startsWith("/uploads/avatars/")) {
                try {
                    Path old = Paths.get("uploads", "avatars",
                            previous.substring("/uploads/avatars/".length()));
                    Files.deleteIfExists(old);
                } catch (IOException ignored) { /* not fatal */ }
            }

            String publicUrl = "/uploads/avatars/" + filename;
            u.setProfileImageUrl(publicUrl);
            u.setUpdatedAt(LocalDateTime.now());
            userRepo.save(u);
            return publicUrl;
        } catch (IOException e) {
            throw new RuntimeException("Failed to store image: " + e.getMessage(), e);
        }
    }

    /** Clear the avatar field and best-effort delete the file on disk. */
    @Transactional
    public void removeAvatar(Integer userId) {
        User u = userRepo.findById(userId)
                .orElseThrow(() -> new RuntimeException("User not found"));

        String previous = u.getProfileImageUrl();
        if (previous != null && previous.startsWith("/uploads/avatars/")) {
            try {
                Path old = Paths.get("uploads", "avatars",
                        previous.substring("/uploads/avatars/".length()));
                Files.deleteIfExists(old);
            } catch (IOException ignored) { /* not fatal */ }
        }

        u.setProfileImageUrl(null);
        u.setUpdatedAt(LocalDateTime.now());
        userRepo.save(u);
    }
}
