package com.university.backend.service;

import com.university.backend.entity.*;
import com.university.backend.entity.Module;
import com.university.backend.enums.UserRole;
import com.university.backend.repository.*;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.*;
import java.util.stream.Collectors;
import java.util.stream.Stream;

/**
 * Global search.
 *
 * Returns matching items across courses, announcements, discussions, users,
 * and clubs — but ONLY items the caller is allowed to see, based on role.
 * The shape is deliberately uniform so the frontend dropdown can render
 * mixed sections without per-type code.
 *
 * Each result item carries:
 *   { type, id, title, subtitle?, link }
 * `link` is the relative URL the frontend should navigate to when clicked.
 */
@Service
@Transactional(readOnly = true)
public class SearchService {

    /** Per-section cap so a single noisy section doesn't bury the others. */
    private static final int PER_SECTION_LIMIT = 6;
    /** Minimum query length — anything shorter is treated as empty. */
    private static final int MIN_Q_LEN = 2;

    private final ModuleRepository moduleRepository;
    private final EnrollmentRepository enrollmentRepository;
    private final TimetableRepository timetableRepository;
    private final DiscussionThreadRepository discussionRepository;
    private final ClubRepository clubRepository;
    private final UserRepository userRepository;

    private final AnnouncementService announcementService;
    private final UserDirectoryService userDirectoryService;

    public SearchService(ModuleRepository moduleRepository, EnrollmentRepository enrollmentRepository, TimetableRepository timetableRepository, DiscussionThreadRepository discussionRepository, ClubRepository clubRepository, UserRepository userRepository, AnnouncementService announcementService, UserDirectoryService userDirectoryService) {
        this.moduleRepository = moduleRepository;
        this.enrollmentRepository = enrollmentRepository;
        this.timetableRepository = timetableRepository;
        this.discussionRepository = discussionRepository;
        this.clubRepository = clubRepository;
        this.userRepository = userRepository;
        this.announcementService = announcementService;
        this.userDirectoryService = userDirectoryService;
    }


    /**
     * @param q       free-text query, case-insensitive
     * @param userId  caller's user id (for role-based filtering)
     * @return one map keyed by section ("courses", "announcements", ...) →
     *         list of result items
     */
    public Map<String, List<Map<String, Object>>> globalSearch(String q, Integer userId) {
        Map<String, List<Map<String, Object>>> out = new LinkedHashMap<>();
        out.put("courses",       List.of());
        out.put("announcements", List.of());
        out.put("discussions",   List.of());
        out.put("users",         List.of());
        out.put("clubs",         List.of());

        if (q == null || q.trim().length() < MIN_Q_LEN) return out;
        final String needle = q.toLowerCase().trim();

        User caller = userRepository.findById(userId).orElse(null);
        if (caller == null) return out;
        UserRole role = caller.getRole();

        out.put("courses",       searchCourses(needle, caller));
        out.put("announcements", searchAnnouncements(needle, caller));
        out.put("discussions",   searchDiscussions(needle));
        out.put("users",         searchUsers(needle, userId));
        out.put("clubs",         searchClubs(needle, role));

        return out;
    }

    // ── Courses ─────────────────────────────────────────────────────────

    private List<Map<String, Object>> searchCourses(String needle, User caller) {
        UserRole role = caller.getRole();

        Stream<Module> modules;
        if (role == UserRole.STUDENT) {
            // Only modules the student is enrolled in.
            modules = enrollmentRepository.findByStudentUserId(caller.getUserId()).stream()
                    .map(Enrollment::getModule)
                    .filter(Objects::nonNull)
                    .distinct();
        } else if (role == UserRole.TEACHER) {
            // Only modules the teacher actually teaches (any timetable slot).
            modules = timetableRepository.findByTeacherUserId(caller.getUserId()).stream()
                    .map(Timetable::getModule)
                    .filter(Objects::nonNull)
                    .distinct();
        } else {
            // ADMIN / DEVELOPER → everything that isn't soft-deleted.
            modules = moduleRepository.findByIsDeletedFalse().stream();
        }

        return modules
                .filter(m -> !m.isDeleted())
                .filter(m -> matches(needle, m.getName(), m.getCode(), m.getDescription()))
                .sorted(Comparator.comparing(
                        (Module m) -> m.getName() == null ? "" : m.getName().toLowerCase()))
                .limit(PER_SECTION_LIMIT)
                .map(m -> {
                    Map<String, Object> o = new LinkedHashMap<>();
                    o.put("type", "course");
                    o.put("id",   m.getModuleId());
                    o.put("title",
                            (m.getCode() != null ? m.getCode() + " — " : "") + m.getName());
                    o.put("subtitle", m.getDescription());
                    o.put("link", "course-detail.html?module=" + m.getModuleId());
                    return o;
                })
                .collect(Collectors.toList());
    }

    // ── Announcements ───────────────────────────────────────────────────

    private List<Map<String, Object>> searchAnnouncements(String needle, User caller) {
        // Reuse the existing role-aware listings — they already enforce
        // visibility (STUDENTS_ONLY / TEACHERS_ONLY / DELEGATES_ONLY / club
        // membership), so we don't duplicate any of that logic here.
        var list = switch (caller.getRole()) {
            case STUDENT  -> announcementService.getForStudent(caller.getUserId());
            case TEACHER  -> announcementService.getForTeacher(caller.getUserId());
            default       -> announcementService.getAll();   // ADMIN / DEVELOPER
        };

        return list.stream()
                .filter(a -> matches(needle, a.getTitle(), a.getMessage()))
                .limit(PER_SECTION_LIMIT)
                .map(a -> {
                    Map<String, Object> o = new LinkedHashMap<>();
                    o.put("type", "announcement");
                    o.put("id",   a.getAnnouncementId());
                    o.put("title", a.getTitle());
                    o.put("subtitle", a.getSenderName() != null
                            ? "From " + a.getSenderName()
                            : null);
                    // Page anchors directly to the card, so the user lands on it.
                    o.put("link", "announcements.html#ann-card-" + a.getAnnouncementId());
                    return o;
                })
                .collect(Collectors.toList());
    }

    // ── Discussions ─────────────────────────────────────────────────────

    private List<Map<String, Object>> searchDiscussions(String needle) {
        // The discussions page is open to all logged-in users; only filter
        // out soft-deleted threads (already handled by the repo finder).
        return discussionRepository.findByDeletedFalseOrderByCreatedAtDesc().stream()
                .filter(t -> matches(needle, t.getTitle(), t.getBody(), t.getTag()))
                .limit(PER_SECTION_LIMIT)
                .map(t -> {
                    Map<String, Object> o = new LinkedHashMap<>();
                    o.put("type", "discussion");
                    o.put("id",   t.getThreadId());
                    o.put("title", t.getTitle());
                    o.put("subtitle", "#" + (t.getTag() == null ? "" : t.getTag())
                            + (t.getAuthor() != null
                               ? " · by " + t.getAuthor().getFullName() : ""));
                    o.put("link", "discussion.html?thread=" + t.getThreadId());
                    return o;
                })
                .collect(Collectors.toList());
    }

    // ── Users ───────────────────────────────────────────────────────────

    private List<Map<String, Object>> searchUsers(String needle, Integer callerId) {
        // Reuse the existing directory service — it already filters out the
        // caller, hides DEVELOPER accounts from non-admins, and does the
        // same case-insensitive match on name / username / email.
        return userDirectoryService.search(needle, null, callerId).stream()
                .limit(PER_SECTION_LIMIT)
                .map(u -> {
                    Map<String, Object> o = new LinkedHashMap<>();
                    o.put("type", "user");
                    o.put("id",   u.get("user_id"));
                    o.put("title", u.get("full_name"));
                    o.put("subtitle", u.get("subtitle"));
                    o.put("link", "profile.html?user_id=" + u.get("user_id"));
                    return o;
                })
                .collect(Collectors.toList());
    }

    // ── Clubs ───────────────────────────────────────────────────────────

    private List<Map<String, Object>> searchClubs(String needle, UserRole role) {
        return clubRepository.findByDeletedFalse().stream()
                .filter(c -> matches(needle, c.getName(), c.getDescription()))
                .sorted(Comparator.comparing(
                        (Club c) -> c.getName() == null ? "" : c.getName().toLowerCase()))
                .limit(PER_SECTION_LIMIT)
                .map(c -> {
                    Map<String, Object> o = new LinkedHashMap<>();
                    o.put("type", "club");
                    o.put("id",   c.getClubId());
                    o.put("title", c.getName());
                    o.put("subtitle", c.getPresident() != null
                            ? "Led by " + c.getPresident().getFullName()
                            : "No leader yet");
                    // Both pages support viewing — admin gets the management page,
                    // everyone else gets the public list.
                    o.put("link", role == UserRole.ADMIN ? "admin-clubs.html" : "clubs.html");
                    return o;
                })
                .collect(Collectors.toList());
    }

    // ── helper ──────────────────────────────────────────────────────────

    /** True if any of the provided fields contains `needle` case-insensitively. */
    private static boolean matches(String needle, String... fields) {
        for (String f : fields) {
            if (f != null && f.toLowerCase().contains(needle)) return true;
        }
        return false;
    }
}
