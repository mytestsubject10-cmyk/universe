package com.university.backend.service;

import com.university.backend.entity.*;
import com.university.backend.enums.UserRole;
import com.university.backend.repository.*;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.*;
import java.util.stream.Collectors;

/**
 * Read-only directory service. Returns the PUBLIC slice of user data —
 * the bits anyone on campus could reasonably know about a fellow user
 * (name, role, photo, specialty/section for students, department/office
 * for teachers).
 *
 * Visibility rule: DEVELOPER accounts are visible ONLY to admins (and to
 * developers themselves looking at their own profile). Everyone else is
 * hidden from the directory and cannot be looked up by ID. This keeps
 * the developer role a back-office concept that students/teachers
 * shouldn't even know exists.
 */
@Service
@Transactional(readOnly = true) // we walk lazy associations into Section -> Specialty / Year
public class UserDirectoryService {

    /** Cap for "browse mode" (empty query) so we don't accidentally serialize the whole user table. */
    private static final int DEFAULT_LIMIT = 50;

    private final UserRepository userRepository;
    private final StudentProfileRepository studentProfileRepository;
    private final TeacherProfileRepository teacherProfileRepository;

    public UserDirectoryService(UserRepository userRepository, StudentProfileRepository studentProfileRepository, TeacherProfileRepository teacherProfileRepository) {
        this.userRepository = userRepository;
        this.studentProfileRepository = studentProfileRepository;
        this.teacherProfileRepository = teacherProfileRepository;
    }


    /**
     * Search users by free text and/or role. Case-insensitive substring
     * match on full_name, username, or email. The caller is excluded from
     * results — DMing yourself isn't a feature.
     *
     * If the caller is NOT an admin, DEVELOPER accounts are filtered out
     * regardless of the requested role filter.
     */
    public List<Map<String, Object>> search(String q, String role, Integer callerId) {
        boolean callerIsAdmin = isAdmin(callerId);

        List<User> base = userRepository.findByDeletedFalse().stream()
                .filter(User::isActive)
                .filter(u -> !u.getUserId().equals(callerId))
                // Non-admins never see developers in the directory.
                .filter(u -> callerIsAdmin || u.getRole() != UserRole.DEVELOPER)
                .collect(Collectors.toList());

        if (role != null && !role.isBlank()) {
            try {
                UserRole r = UserRole.valueOf(role.toUpperCase());
                // Defensive: even if a non-admin somehow asks for role=DEVELOPER
                // (e.g. by URL-tampering), the filter above already removed them,
                // so the result will simply be empty.
                base = base.stream().filter(u -> u.getRole() == r).collect(Collectors.toList());
            } catch (IllegalArgumentException ignored) {
                // unknown role -> treat as no filter rather than blow up
            }
        }

        if (q != null && !q.isBlank()) {
            String needle = q.toLowerCase().trim();
            base = base.stream()
                    .filter(u -> matches(u, needle))
                    .collect(Collectors.toList());
        }

        return base.stream()
                .sorted(Comparator.comparing(
                        (User u) -> u.getFullName() == null ? "" : u.getFullName().toLowerCase()))
                .limit(DEFAULT_LIMIT)
                .map(this::toDirectoryEntry)
                .collect(Collectors.toList());
    }

    /**
     * Full public profile for one user. Always includes the basic identity
     * block; adds a role-specific block when there's a matching profile row.
     *
     * Non-admins cannot view developer profiles — pretend they don't exist.
     */
    public Map<String, Object> getPublicProfile(Integer userId, Integer callerId) {
        User u = userRepository.findById(userId)
                .orElseThrow(() -> new RuntimeException("User not found"));
        if (u.isDeleted()) {
            throw new RuntimeException("User not found");
        }

        // Hide developer profiles from non-admins. Allow developers to view
        // their own profile (caller == target).
        if (u.getRole() == UserRole.DEVELOPER
                && !isAdmin(callerId)
                && !u.getUserId().equals(callerId)) {
            throw new RuntimeException("User not found");
        }

        Map<String, Object> out = new LinkedHashMap<>();
        out.put("user_id", u.getUserId());
        out.put("username", u.getUsername());
        out.put("full_name", u.getFullName());
        out.put("email", u.getEmail());
        out.put("role", u.getRole().name());
        out.put("profile_image_url", u.getProfileImageUrl());
        out.put("is_active", u.isActive());

        if (u.getRole() == UserRole.STUDENT) {
            studentProfileRepository.findByUserUserId(userId).ifPresent(sp -> {
                Map<String, Object> details = new LinkedHashMap<>();
                if (sp.getSection() != null) {
                    Section sec = sp.getSection();
                    details.put("section_name", sec.getName());
                    if (sec.getSpecialty() != null) {
                        details.put("specialty_name", sec.getSpecialty().getName());
                    }
                    if (sec.getYear() != null) {
                        details.put("academic_year", sec.getYear().getLabel());
                    }
                }
                if (sp.getGroup() != null) {
                    details.put("group_name", sp.getGroup().getName());
                }
                details.put("is_delegate", sp.isDelegate());
                out.put("student", details);
            });
        } else if (u.getRole() == UserRole.TEACHER) {
            teacherProfileRepository.findByUserUserId(userId).ifPresent(tp -> {
                Map<String, Object> details = new LinkedHashMap<>();
                details.put("department", tp.getDepartment());
                details.put("academic_rank",
                        tp.getAcademicRank() != null ? tp.getAcademicRank().name() : null);
                details.put("office_location", tp.getOfficeLocation());
                details.put("office_number", tp.getOfficeNumber());
                details.put("research_area", tp.getResearchArea());
                details.put("bio_extended", tp.getBioExtended());
                details.put("personal_website", tp.getPersonalWebsite());
                out.put("teacher", details);
            });
        }

        return out;
    }

    // ─── helpers ─────────────────────────────────────────────

    private boolean isAdmin(Integer userId) {
        if (userId == null) return false;
        return userRepository.findById(userId)
                .map(u -> u.getRole() == UserRole.ADMIN)
                .orElse(false);
    }

    private boolean matches(User u, String needle) {
        return (u.getFullName() != null && u.getFullName().toLowerCase().contains(needle))
            || (u.getUsername() != null && u.getUsername().toLowerCase().contains(needle))
            || (u.getEmail() != null    && u.getEmail().toLowerCase().contains(needle));
    }

    private Map<String, Object> toDirectoryEntry(User u) {
        Map<String, Object> r = new LinkedHashMap<>();
        r.put("user_id", u.getUserId());
        r.put("full_name", u.getFullName());
        r.put("username", u.getUsername());
        r.put("role", u.getRole().name());
        r.put("profile_image_url", u.getProfileImageUrl());

        String subtitle;
        switch (u.getRole()) {
            case STUDENT:
                StudentProfile sp = studentProfileRepository.findByUserUserId(u.getUserId()).orElse(null);
                if (sp != null && sp.getSection() != null) {
                    Section sec = sp.getSection();
                    String spec = sec.getSpecialty() != null ? sec.getSpecialty().getName() : null;
                    subtitle = spec != null ? spec + " · " + sec.getName() : sec.getName();
                } else {
                    subtitle = "Student";
                }
                break;
            case TEACHER:
                TeacherProfile tp = teacherProfileRepository.findByUserUserId(u.getUserId()).orElse(null);
                subtitle = (tp != null && tp.getDepartment() != null) ? tp.getDepartment() : "Teacher";
                break;
            case ADMIN:
                subtitle = "Administrator";
                break;
            case DEVELOPER:
                subtitle = "Developer";
                break;
            default:
                subtitle = u.getRole().name();
        }
        r.put("subtitle", subtitle);
        return r;
    }
}
