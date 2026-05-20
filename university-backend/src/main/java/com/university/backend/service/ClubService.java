package com.university.backend.service;

import com.university.backend.entity.*;
import com.university.backend.enums.UserRole;
import com.university.backend.repository.*;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.*;
import java.util.stream.Collectors;

/**
 * Clubs.
 *
 * Tag model
 * ─────────
 *   - "Club leader" = the row uni_sys.clubs.president_id (1:1 with a User).
 *     Set/cleared by an ADMIN. Only the leader can post announcements
 *     scoped to the club.
 *   - "Club member" = a row in uni_sys.club_memberships keyed (club_id, student_id).
 *     Self-service: any STUDENT can join or leave any non-deleted club.
 *
 * Visibility policy (used by AnnouncementService):
 *   A club-targeted announcement is visible to → club members + club leader
 *   + every TEACHER + every ADMIN. Other students see nothing.
 */
@Service
public class ClubService {

    private final ClubRepository clubRepository;
    private final ClubMembershipRepository membershipRepository;
    private final UserRepository userRepository;

    public ClubService(ClubRepository clubRepository, ClubMembershipRepository membershipRepository, UserRepository userRepository) {
        this.clubRepository = clubRepository;
        this.membershipRepository = membershipRepository;
        this.userRepository = userRepository;
    }


    // ───────────────────────────── READ ─────────────────────────────────

    @Transactional(readOnly = true)
    public List<Map<String, Object>> listAll(Integer viewerUserId) {
        return clubRepository.findByDeletedFalse().stream()
                .map(c -> toMap(c, viewerUserId))
                .collect(Collectors.toList());
    }

    @Transactional(readOnly = true)
    public Map<String, Object> getOne(Integer clubId, Integer viewerUserId) {
        Club c = clubRepository.findByClubIdAndDeletedFalse(clubId)
                .orElseThrow(() -> new RuntimeException("Club not found"));
        Map<String, Object> m = toMap(c, viewerUserId);
        m.put("members", membershipRepository.findByClubClubId(clubId).stream()
                .map(this::memberMap)
                .collect(Collectors.toList()));
        return m;
    }

    /** Clubs led by `userId`. */
    @Transactional(readOnly = true)
    public List<Map<String, Object>> myLedClubs(Integer userId) {
        return clubRepository.findByPresidentUserIdAndDeletedFalse(userId).stream()
                .map(c -> toMap(c, userId))
                .collect(Collectors.toList());
    }

    /**
     * All club ids the given user is "associated with" — leads or is a member of.
     * Used by AnnouncementService to compute visibility.
     */
    @Transactional(readOnly = true)
    public Set<Integer> clubIdsForUser(Integer userId) {
        Set<Integer> ids = new HashSet<>();
        clubRepository.findByPresidentUserIdAndDeletedFalse(userId)
                .forEach(c -> ids.add(c.getClubId()));
        membershipRepository.findByStudentUserId(userId)
                .forEach(m -> ids.add(m.getClub().getClubId()));
        return ids;
    }

    /**
     * All user ids that should receive a club announcement.
     * = members + leader + every TEACHER + every ADMIN.
     */
    @Transactional(readOnly = true)
    public Set<Integer> recipientsForClub(Integer clubId) {
        Set<Integer> ids = new HashSet<>();
        Club c = clubRepository.findByClubIdAndDeletedFalse(clubId).orElse(null);
        if (c == null) return ids;

        if (c.getPresident() != null) ids.add(c.getPresident().getUserId());
        membershipRepository.findByClubClubId(clubId)
                .forEach(m -> ids.add(m.getStudent().getUserId()));

        // Staff always sees club posts.
        userRepository.findByRole(UserRole.TEACHER).forEach(u -> ids.add(u.getUserId()));
        userRepository.findByRole(UserRole.ADMIN).forEach(u -> ids.add(u.getUserId()));
        return ids;
    }

    public boolean isLeaderOf(Integer clubId, Integer userId) {
        return clubRepository.findByClubIdAndDeletedFalse(clubId)
                .map(c -> c.getPresident() != null
                        && c.getPresident().getUserId().equals(userId))
                .orElse(false);
    }

    // ───────────────────────────── WRITE ────────────────────────────────

    /** ADMIN creates a club. Optionally assigns a leader (any user, but typically a STUDENT). */
    @Transactional
    public Map<String, Object> create(String name, String description, Integer leaderUserId) {
        if (name == null || name.isBlank()) throw new RuntimeException("Name is required");
        if (clubRepository.existsByNameIgnoreCase(name.trim()))
            throw new RuntimeException("A club with that name already exists");

        Club c = new Club();
        c.setName(name.trim());
        c.setDescription(description);
        if (leaderUserId != null) {
            c.setPresident(userRepository.findById(leaderUserId)
                    .orElseThrow(() -> new RuntimeException("Leader user not found")));
        }
        c.setUpdatedAt(LocalDateTime.now());
        return toMap(clubRepository.save(c), null);
    }

    /** ADMIN updates name, description, or assigns/clears the leader. */
    @Transactional
    public Map<String, Object> update(Integer clubId, Map<String, Object> body) {
        Club c = clubRepository.findByClubIdAndDeletedFalse(clubId)
                .orElseThrow(() -> new RuntimeException("Club not found"));

        if (body.containsKey("name")) {
            String n = strOrNull(body.get("name"));
            if (n == null || n.isBlank()) throw new RuntimeException("Name cannot be empty");
            c.setName(n.trim());
        }
        if (body.containsKey("description")) {
            c.setDescription(strOrNull(body.get("description")));
        }
        if (body.containsKey("leader_user_id")) {
            Integer lid = intOrNull(body.get("leader_user_id"));
            if (lid == null) {
                c.setPresident(null);
            } else {
                c.setPresident(userRepository.findById(lid)
                        .orElseThrow(() -> new RuntimeException("Leader user not found")));
            }
        }
        c.setUpdatedAt(LocalDateTime.now());
        return toMap(clubRepository.save(c), null);
    }

    /** ADMIN soft-deletes a club. */
    @Transactional
    public void softDelete(Integer clubId, Integer adminUserId) {
        Club c = clubRepository.findByClubIdAndDeletedFalse(clubId)
                .orElseThrow(() -> new RuntimeException("Club not found"));
        c.setDeleted(true);
        c.setDeletedAt(LocalDateTime.now());
        c.setDeletedBy(adminUserId);
        clubRepository.save(c);
    }

    /** STUDENT joins a club (idempotent — duplicate join is a no-op). */
    @Transactional
    public void join(Integer clubId, Integer studentUserId) {
        Club c = clubRepository.findByClubIdAndDeletedFalse(clubId)
                .orElseThrow(() -> new RuntimeException("Club not found"));
        User u = userRepository.findById(studentUserId)
                .orElseThrow(() -> new RuntimeException("User not found"));
        if (u.getRole() != UserRole.STUDENT) {
            throw new RuntimeException("Only students can join a club");
        }
        if (membershipRepository.existsByClubClubIdAndStudentUserId(clubId, studentUserId)) {
            return; // already a member
        }
        ClubMembership m = ClubMembership.builder()
                .club(c)
                .student(u)
                .role("MEMBER")
                .joinedAt(LocalDate.now())
                .updatedAt(LocalDateTime.now())
                .build();
        membershipRepository.save(m);
    }

    /** STUDENT leaves a club. Idempotent — leaving twice doesn't error. */
    @Transactional
    public void leave(Integer clubId, Integer studentUserId) {
        if (membershipRepository.existsByClubClubIdAndStudentUserId(clubId, studentUserId)) {
            membershipRepository.deleteByClubClubIdAndStudentUserId(clubId, studentUserId);
        }
    }

    // ───────────────────────────── helpers ──────────────────────────────

    private Map<String, Object> toMap(Club c, Integer viewerUserId) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("club_id", c.getClubId());
        m.put("name", c.getName());
        m.put("description", c.getDescription());
        m.put("logo_url", c.getLogoUrl());
        m.put("leader_user_id",
                c.getPresident() != null ? c.getPresident().getUserId() : null);
        m.put("leader_name",
                c.getPresident() != null ? c.getPresident().getFullName() : null);
        m.put("member_count", membershipRepository.countByClubClubId(c.getClubId()));

        if (viewerUserId != null) {
            boolean isLeader = c.getPresident() != null
                    && c.getPresident().getUserId().equals(viewerUserId);
            boolean isMember = membershipRepository
                    .existsByClubClubIdAndStudentUserId(c.getClubId(), viewerUserId);
            m.put("is_leader", isLeader);
            m.put("is_member", isMember);
        }
        return m;
    }

    private Map<String, Object> memberMap(ClubMembership m) {
        Map<String, Object> o = new LinkedHashMap<>();
        o.put("user_id", m.getStudent().getUserId());
        o.put("full_name", m.getStudent().getFullName());
        o.put("role", m.getRole());
        o.put("joined_at", m.getJoinedAt());
        return o;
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
}
