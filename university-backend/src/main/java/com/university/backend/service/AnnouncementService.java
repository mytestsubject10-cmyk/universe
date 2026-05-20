package com.university.backend.service;

import com.university.backend.dto.response.AnnouncementResponse;
import com.university.backend.entity.*;
import com.university.backend.enums.UserRole;
import com.university.backend.enums.VisibilityLevel;
import com.university.backend.repository.*;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDateTime;
import java.util.*;
import java.util.stream.Collectors;

/**
 * Audience model
 * --------------
 * The DB has a CHECK constraint that requires exactly ONE of
 *   { is_broadcast, target_specialty_id, target_section_id, target_group_id, target_club_id }
 * to be set. We respect that and use `visibility_level` to express the
 * "who" (Everyone / Teachers only / Students only / Delegates+staff) on top
 * of the structural filter. The mapping is:
 *
 *   Everyone university-wide      -> is_broadcast=true,  visibility=PUBLIC
 *   Teachers only                 -> is_broadcast=true,  visibility=TEACHERS_ONLY
 *   All students                  -> is_broadcast=true,  visibility=STUDENTS_ONLY
 *   Admins + teachers + delegates -> is_broadcast=true,  visibility=DELEGATES_ONLY
 *   Students of specialty X       -> target_specialty_id=X,  visibility=STUDENTS_ONLY
 *   Students of section S         -> target_section_id=S,    visibility=STUDENTS_ONLY
 *   Students of group G           -> target_group_id=G,      visibility=STUDENTS_ONLY
 *   Club C                        -> target_club_id=C,       visibility=PUBLIC
 *                                    (visible to club members + teachers + admins)
 *
 * Picking "All" at any cascade level just stops there and uses the parent's
 * id as the target — no need to drill further.
 */
@Service
public class AnnouncementService {

    private final AnnouncementRepository announcementRepository;
    private final UserRepository userRepository;
    private final StudentProfileRepository studentProfileRepository;
    private final SectionRepository sectionRepository;
    private final StudentGroupRepository studentGroupRepository;
    private final ClubRepository clubRepository;
    private final ClubService clubService;
    private final NotificationService notificationService;

    public AnnouncementService(AnnouncementRepository announcementRepository, UserRepository userRepository, StudentProfileRepository studentProfileRepository, SectionRepository sectionRepository, StudentGroupRepository studentGroupRepository, ClubRepository clubRepository, ClubService clubService, NotificationService notificationService) {
        this.announcementRepository = announcementRepository;
        this.userRepository = userRepository;
        this.studentProfileRepository = studentProfileRepository;
        this.sectionRepository = sectionRepository;
        this.studentGroupRepository = studentGroupRepository;
        this.clubRepository = clubRepository;
        this.clubService = clubService;
        this.notificationService = notificationService;
    }


    // ───────────────────────────────────────────────────────────────────────
    // READ
    // ───────────────────────────────────────────────────────────────────────

    /** Announcements visible to a student (broadcast + targeted), filtered by visibility. */
    @Transactional(readOnly = true)
    public List<AnnouncementResponse> getForStudent(Integer userId) {
        StudentProfile sp = studentProfileRepository.findByUserUserId(userId).orElse(null);
        boolean isDelegate = sp != null && sp.isDelegate();

        Set<Integer> seen = new LinkedHashSet<>();
        List<Announcement> results = new ArrayList<>();

        // Broadcasts — only those visible to this student given their delegate status
        for (Announcement a : announcementRepository.findByIsBroadcastTrue()) {
            if (isVisibleToStudent(a, isDelegate)) results.add(a);
        }

        if (sp != null) {
            if (sp.getSection() != null)
                results.addAll(announcementRepository.findByTargetSectionId(sp.getSection().getSectionId()));
            if (sp.getGroup() != null)
                results.addAll(announcementRepository.findByTargetGroupId(sp.getGroup().getGroupId()));
            if (sp.getSection() != null && sp.getSection().getSpecialty() != null)
                results.addAll(announcementRepository.findByTargetSpecialtyId(
                        sp.getSection().getSpecialty().getSpecialtyId()));
        }

        // Club announcements: only the ones for clubs this student leads or has joined.
        Set<Integer> myClubIds = clubService.clubIdsForUser(userId);
        if (!myClubIds.isEmpty()) {
            results.addAll(announcementRepository.findByTargetClubIdIn(myClubIds));
        }

        return results.stream()
                .filter(a -> seen.add(a.getAnnouncementId()))
                // Targeted announcements with TEACHERS_ONLY / DELEGATES_ONLY shouldn't reach
                // ineligible students even if they happen to share a target id. Club posts
                // skip this filter — their visibility is enforced by club membership above.
                .filter(a -> a.getTargetClubId() != null || isVisibleToStudent(a, isDelegate))
                .sorted(Comparator.comparing(Announcement::getCreatedAt,
                        Comparator.nullsLast(Comparator.reverseOrder())))
                .map(this::map)
                .collect(Collectors.toList());
    }

    /**
     * Announcements visible to a teacher.
     * Includes broadcasts visible to teachers (PUBLIC, TEACHERS_ONLY, DELEGATES_ONLY),
     * anything the teacher authored, and EVERY club post.
     */
    public List<AnnouncementResponse> getForTeacher(Integer viewerId) {
        return announcementRepository.findAll().stream()
                .filter(a -> a.getTargetClubId() != null
                        || isVisibleToTeachers(a)
                        || (a.getSender() != null
                            && viewerId != null
                            && viewerId.equals(a.getSender().getUserId())))
                .sorted(Comparator.comparing(Announcement::getCreatedAt,
                        Comparator.nullsLast(Comparator.reverseOrder())))
                .map(this::map)
                .collect(Collectors.toList());
    }

    /**
     * Announcements visible to a developer.
     * Developers see PUBLIC broadcasts (university-wide) and any announcement
     * explicitly addressed to the DEVELOPERS audience (visibility=DEVELOPERS_ONLY).
     * They are excluded from student/teacher/delegate-targeted content.
     */
    public List<AnnouncementResponse> getForDeveloper() {
        return announcementRepository.findAll().stream()
                .filter(a -> a.isBroadcast() && (
                        a.getVisibilityLevel() == VisibilityLevel.PUBLIC ||
                        a.getVisibilityLevel() == VisibilityLevel.DEVELOPERS_ONLY))
                .sorted(Comparator.comparing(Announcement::getCreatedAt,
                        Comparator.nullsLast(Comparator.reverseOrder())))
                .map(this::map)
                .collect(Collectors.toList());
    }

    /** All announcements — admin-only view. Admins see everything. */
    public List<AnnouncementResponse> getAll() {
        return announcementRepository.findAll().stream()
                .sorted(Comparator.comparing(Announcement::getCreatedAt,
                        Comparator.nullsLast(Comparator.reverseOrder())))
                .map(this::map)
                .collect(Collectors.toList());
    }

    /**
     * Visibility check for a STUDENT viewer.
     * - PUBLIC, STUDENTS_ONLY → any student
     * - DELEGATES_ONLY        → delegates only
     * - TEACHERS_ONLY, ADMIN_ONLY → no students
     */
    private boolean isVisibleToStudent(Announcement a, boolean isDelegate) {
        VisibilityLevel v = a.getVisibilityLevel();
        if (v == null || v == VisibilityLevel.PUBLIC || v == VisibilityLevel.STUDENTS_ONLY) {
            return true;
        }
        if (v == VisibilityLevel.DELEGATES_ONLY) {
            return isDelegate;
        }
        return false;
    }

    /**
     * Visibility for TEACHER viewers.
     * Teachers see PUBLIC, TEACHERS_ONLY, and DELEGATES_ONLY (they're staff
     * for delegate-targeted briefings).
     */
    private boolean isVisibleToTeachers(Announcement a) {
        VisibilityLevel v = a.getVisibilityLevel();
        return v == null
                || v == VisibilityLevel.PUBLIC
                || v == VisibilityLevel.TEACHERS_ONLY
                || v == VisibilityLevel.DELEGATES_ONLY;
    }

    // ───────────────────────────────────────────────────────────────────────
    // CREATE
    // ───────────────────────────────────────────────────────────────────────

    /**
     * Create an announcement.
     *
     * Frontend sends a normalised audience descriptor:
     *   {
     *     title, message, is_pinned,
     *     audience: "EVERYONE" | "TEACHERS" | "STUDENTS" | "STAFF_AND_DELEGATES" | "CLUB",
     *     specialty_id?, section_id?, group_id?,   // when audience=STUDENTS
     *     club_id?                                 // when audience=CLUB
     *   }
     *
     * Legacy keys (is_broadcast, target_*_id, visibility_level) are still
     * accepted as a fallback so older clients keep working.
     */
    @Transactional
    public AnnouncementResponse create(Integer senderId, Map<String, Object> body) {
        User sender = userRepository.findById(senderId)
                .orElseThrow(() -> new RuntimeException("Sender not found"));

        String title   = strOrNull(body.get("title"));
        String message = strOrNull(body.get("message"));
        if (title == null || title.isBlank())   throw new RuntimeException("Title is required");
        if (message == null || message.isBlank()) throw new RuntimeException("Message is required");

        Announcement a = new Announcement();
        a.setSender(sender);
        a.setTitle(title.trim());
        a.setMessage(message.trim());
        a.setPinned(Boolean.TRUE.equals(body.get("is_pinned")));

        // Resolve audience → (target columns, visibility_level)
        applyAudience(a, body, sender);

        a.setCreatedAt(LocalDateTime.now());
        a.setUpdatedAt(LocalDateTime.now());

        Announcement saved = announcementRepository.save(a);

        // Fan out notifications. Wrapped in try/catch: a fan-out failure
        // should never make the announcement post itself fail.
        try {
            Set<Integer> recipientIds = resolveRecipientIds(saved);
            recipientIds.remove(senderId);
            if (!recipientIds.isEmpty()) {
                String senderName = sender.getFullName() != null ? sender.getFullName() : "Someone";
                notificationService.createMany(
                    recipientIds,
                    "Announcement: " + saved.getTitle(),
                    "From " + senderName,
                    "ANNOUNCEMENT",
                    "/announcements.html"
                );
            }
        } catch (Exception ignored) { /* best-effort */ }

        return map(saved);
    }

    /**
     * Resolve an announcement's audience to a concrete set of user ids.
     * Mirrors the audience model in applyAudience().
     */
    private Set<Integer> resolveRecipientIds(Announcement a) {
        Set<Integer> ids = new HashSet<>();

        // Club post → members + leader + teachers + admins.
        if (a.getTargetClubId() != null) {
            return clubService.recipientsForClub(a.getTargetClubId());
        }

        // Targeted (non-broadcast) student audience.
        if (!a.isBroadcast()) {
            if (a.getTargetGroupId() != null) {
                studentProfileRepository.findByGroupGroupId(a.getTargetGroupId())
                    .forEach(sp -> ids.add(sp.getUser().getUserId()));
            } else if (a.getTargetSectionId() != null) {
                studentProfileRepository.findBySectionSectionId(a.getTargetSectionId())
                    .forEach(sp -> ids.add(sp.getUser().getUserId()));
            } else if (a.getTargetSpecialtyId() != null) {
                studentProfileRepository.findBySectionSpecialtySpecialtyId(a.getTargetSpecialtyId())
                    .forEach(sp -> ids.add(sp.getUser().getUserId()));
            }
            return ids;
        }

        // Broadcast audience driven by visibility level.
        VisibilityLevel v = a.getVisibilityLevel();
        if (v == null || v == VisibilityLevel.PUBLIC) {
            // Everyone in the academic community (students + teachers + admins + developers).
            // Developers now have an announcements section on their dashboard.
            userRepository.findByDeletedFalse().stream()
                .forEach(u -> ids.add(u.getUserId()));
        } else if (v == VisibilityLevel.STUDENTS_ONLY) {
            userRepository.findByRole(UserRole.STUDENT)
                .forEach(u -> ids.add(u.getUserId()));
        } else if (v == VisibilityLevel.TEACHERS_ONLY) {
            userRepository.findByRole(UserRole.TEACHER)
                .forEach(u -> ids.add(u.getUserId()));
        } else if (v == VisibilityLevel.DELEGATES_ONLY) {
            // Admins + teachers + every delegate student.
            userRepository.findByRole(UserRole.ADMIN)
                .forEach(u -> ids.add(u.getUserId()));
            userRepository.findByRole(UserRole.TEACHER)
                .forEach(u -> ids.add(u.getUserId()));
            studentProfileRepository.findByDelegateTrue()
                .forEach(sp -> ids.add(sp.getUser().getUserId()));
        } else if (v == VisibilityLevel.DEVELOPERS_ONLY) {
            // Only DEVELOPER role users receive this notification.
            userRepository.findByRole(UserRole.DEVELOPER)
                .forEach(u -> ids.add(u.getUserId()));
        }
        return ids;
    }

    // ───────────────────────────────────────────────────────────────────────
    // UPDATE / DELETE
    // ───────────────────────────────────────────────────────────────────────

    /**
     * Edit an existing announcement.
     *
     * Authorization rules:
     *   - The original author can always edit (admins, teachers, club leaders).
     *   - Admins can edit anyone's announcement.
     *   - Anyone else gets a 403.
     */
    @Transactional
    public AnnouncementResponse update(Integer announcementId, Integer editorUserId,
                                       Map<String, Object> body) {
        Announcement a = announcementRepository.findById(announcementId)
                .orElseThrow(() -> new RuntimeException("Announcement not found"));

        User editor = userRepository.findById(editorUserId)
                .orElseThrow(() -> new RuntimeException("User not found"));

        if (!canModify(a, editor)) {
            throw new SecurityException("Not allowed to edit this announcement");
        }

        if (body.containsKey("title")) {
            String title = strOrNull(body.get("title"));
            if (title == null || title.isBlank()) throw new RuntimeException("Title cannot be empty");
            a.setTitle(title.trim());
        }
        if (body.containsKey("message")) {
            String message = strOrNull(body.get("message"));
            if (message == null || message.isBlank()) throw new RuntimeException("Message cannot be empty");
            a.setMessage(message.trim());
        }
        if (body.containsKey("is_pinned")) {
            a.setPinned(Boolean.TRUE.equals(body.get("is_pinned")));
        }

        a.setUpdatedAt(LocalDateTime.now());
        return map(announcementRepository.save(a));
    }

    @Transactional
    public void delete(Integer announcementId, Integer editorUserId) {
        Announcement a = announcementRepository.findById(announcementId)
                .orElseThrow(() -> new RuntimeException("Announcement not found"));

        User editor = userRepository.findById(editorUserId)
                .orElseThrow(() -> new RuntimeException("User not found"));

        if (!canModify(a, editor)) {
            throw new SecurityException("Not allowed to delete this announcement");
        }

        announcementRepository.delete(a);
    }

    /** Author or admin. */
    private boolean canModify(Announcement a, User editor) {
        if (editor.getRole() == UserRole.ADMIN) return true;
        return a.getSender() != null
                && a.getSender().getUserId().equals(editor.getUserId());
    }

    /**
     * Decide which target column gets set and which visibility_level applies.
     * Enforces the DB CHECK constraint (exactly one structural target) and
     * applies role-based authorisation.
     */
    private void applyAudience(Announcement a, Map<String, Object> body, User sender) {
        String audience = strOrNull(body.get("audience"));

        // ── Legacy fallback (older client) ───────────────────────────────
        if (audience == null) {
            a.setBroadcast(Boolean.TRUE.equals(body.get("is_broadcast")));
            a.setTargetSpecialtyId(intOrNull(body.get("target_specialty_id")));
            a.setTargetSectionId(validateSectionId(intOrNull(body.get("target_section_id"))));
            a.setTargetGroupId(validateGroupId(intOrNull(body.get("target_group_id"))));
            a.setTargetClubId(validateClubLeadership(
                    intOrNull(body.get("target_club_id")), sender));

            String legacy = strOrNull(body.get("visibility_level"));
            a.setVisibilityLevel(legacy != null
                    ? VisibilityLevel.valueOf(legacy)
                    : VisibilityLevel.PUBLIC);

            // If nothing was set, default to broadcast PUBLIC so the CHECK
            // constraint is still satisfied.
            if (!a.isBroadcast()
                    && a.getTargetSpecialtyId() == null
                    && a.getTargetSectionId() == null
                    && a.getTargetGroupId() == null
                    && a.getTargetClubId() == null) {
                a.setBroadcast(true);
            }
            return;
        }

        // ── New unified model ────────────────────────────────────────────
        boolean isTeacher = sender.getRole() == UserRole.TEACHER;
        boolean isStudent = sender.getRole() == UserRole.STUDENT;

        switch (audience.toUpperCase(Locale.ROOT)) {
            case "EVERYONE" -> {
                if (isTeacher || isStudent) throw new RuntimeException(
                        "Only admins can send university-wide announcements.");
                a.setBroadcast(true);
                a.setVisibilityLevel(VisibilityLevel.PUBLIC);
            }
            case "TEACHERS" -> {
                if (isTeacher || isStudent) throw new RuntimeException(
                        "Only admins can target other teachers.");
                a.setBroadcast(true);
                a.setVisibilityLevel(VisibilityLevel.TEACHERS_ONLY);
            }
            case "STAFF_AND_DELEGATES" -> {
                // Admin-only audience: admins + teachers + delegate students.
                // Teachers can't post here either — by spec the audience is
                // "the people who'd attend a delegate meeting", and that
                // briefing comes from administration.
                if (isTeacher || isStudent) throw new RuntimeException(
                        "Only admins can send announcements to staff and delegates.");
                a.setBroadcast(true);
                a.setVisibilityLevel(VisibilityLevel.DELEGATES_ONLY);
            }
            case "STUDENTS" -> {
                if (isStudent) throw new RuntimeException(
                        "Students can only post to their own clubs.");
                a.setVisibilityLevel(VisibilityLevel.STUDENTS_ONLY);
                Integer specialtyId = intOrNull(body.get("specialty_id"));
                Integer sectionId   = intOrNull(body.get("section_id"));
                Integer groupId     = intOrNull(body.get("group_id"));

                // Cascade: most-specific wins; absent value means "All" at that level.
                if (groupId != null) {
                    a.setTargetGroupId(validateGroupId(groupId));
                } else if (sectionId != null) {
                    a.setTargetSectionId(validateSectionId(sectionId));
                } else if (specialtyId != null) {
                    a.setTargetSpecialtyId(specialtyId);
                } else {
                    // All students, no structural filter
                    a.setBroadcast(true);
                }
            }
            case "CLUB" -> {
                Integer clubId = intOrNull(body.get("club_id"));
                if (clubId == null) throw new RuntimeException(
                        "club_id is required for a CLUB announcement.");
                a.setTargetClubId(validateClubLeadership(clubId, sender));
                // Visibility stays PUBLIC; gated by membership in the readers.
                a.setVisibilityLevel(VisibilityLevel.PUBLIC);
            }
            case "DEVELOPERS" -> {
                if (isTeacher || isStudent) throw new RuntimeException(
                        "Only admins can send announcements to developers.");
                a.setBroadcast(true);
                a.setVisibilityLevel(VisibilityLevel.DEVELOPERS_ONLY);
            }
            default -> throw new RuntimeException("Unknown audience: " + audience);
        }
    }

    /**
     * Authorisation: the sender must be the leader of the club, OR an admin.
     * Throws if not. Returns the same id on success (or null untouched).
     */
    private Integer validateClubLeadership(Integer clubId, User sender) {
        if (clubId == null) return null;
        if (!clubRepository.findByClubIdAndDeletedFalse(clubId).isPresent()) {
            throw new RuntimeException("Club not found: " + clubId);
        }
        if (sender.getRole() == UserRole.ADMIN) return clubId;
        if (clubService.isLeaderOf(clubId, sender.getUserId())) return clubId;
        throw new RuntimeException("Only the club leader (or an admin) can post to this club.");
    }

    private Integer validateSectionId(Integer sectionId) {
        if (sectionId == null) return null;
        if (!sectionRepository.existsById(sectionId)) {
            throw new RuntimeException("Section not found: " + sectionId);
        }
        return sectionId;
    }

    private Integer validateGroupId(Integer groupId) {
        if (groupId == null) return null;
        if (!studentGroupRepository.existsById(groupId)) {
            throw new RuntimeException("Group not found: " + groupId);
        }
        return groupId;
    }

    private static String strOrNull(Object o) {
        return o == null ? null : String.valueOf(o);
    }
    private static Integer intOrNull(Object o) {
        if (o == null) return null;
        if (o instanceof Number n) return n.intValue();
        String s = String.valueOf(o).trim();
        if (s.isEmpty() || "null".equalsIgnoreCase(s)) return null;
        try { return Integer.parseInt(s); } catch (NumberFormatException e) { return null; }
    }

    private AnnouncementResponse map(Announcement a) {
        String clubName = null;
        if (a.getTargetClubId() != null) {
            clubName = clubRepository.findById(a.getTargetClubId())
                    .map(Club::getName).orElse(null);
        }
        return AnnouncementResponse.builder()
                .announcementId(a.getAnnouncementId())
                .senderId(a.getSender() != null ? a.getSender().getUserId() : null)
                .senderName(a.getSender() != null ? a.getSender().getFullName() : null)
                .senderRole(a.getSender() != null ? a.getSender().getRole().name() : null)
                .title(a.getTitle())
                .message(a.getMessage())
                .isBroadcast(a.isBroadcast())
                .isPinned(a.isPinned())
                .visibilityLevel(a.getVisibilityLevel() != null ? a.getVisibilityLevel().name() : null)
                .targetGroupId(a.getTargetGroupId())
                .targetSectionId(a.getTargetSectionId())
                .targetSpecialtyId(a.getTargetSpecialtyId())
                .targetClubId(a.getTargetClubId())
                .targetClubName(clubName)
                .createdAt(a.getCreatedAt())
                .updatedAt(a.getUpdatedAt())
                .build();
    }
}
