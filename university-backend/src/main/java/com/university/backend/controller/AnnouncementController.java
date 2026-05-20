package com.university.backend.controller;

import com.university.backend.entity.AnnouncementRead;
import com.university.backend.entity.User;
import com.university.backend.enums.UserRole;
import com.university.backend.repository.AnnouncementReadRepository;
import com.university.backend.repository.AnnouncementRepository;
import com.university.backend.repository.ClubRepository;
import com.university.backend.repository.SectionRepository;
import com.university.backend.repository.SpecialtyRepository;
import com.university.backend.repository.StudentGroupRepository;
import com.university.backend.repository.UserRepository;
import com.university.backend.service.AnnouncementService;
import com.university.backend.service.ClubService;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.core.userdetails.UserDetails;
import org.springframework.web.bind.annotation.*;

import java.time.LocalDateTime;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.stream.Collectors;

@RestController
@RequestMapping("/api/announcements")
public class AnnouncementController {

    private final AnnouncementService      announcementService;
    private final AnnouncementRepository   announcementRepo;
    private final UserRepository           userRepository;
    private final AnnouncementReadRepository announcementReadRepo;

    // For the audience-picker lookup endpoint
    private final SpecialtyRepository     specialtyRepository;
    private final SectionRepository       sectionRepository;
    private final StudentGroupRepository  studentGroupRepository;
    private final ClubRepository          clubRepository;
    private final ClubService             clubService;

    public AnnouncementController(AnnouncementService announcementService, AnnouncementRepository announcementRepo, UserRepository userRepository, AnnouncementReadRepository announcementReadRepo, SpecialtyRepository specialtyRepository, SectionRepository sectionRepository, StudentGroupRepository studentGroupRepository, ClubRepository clubRepository, ClubService clubService) {
        this.announcementService = announcementService;
        this.announcementRepo = announcementRepo;
        this.userRepository = userRepository;
        this.announcementReadRepo = announcementReadRepo;
        this.specialtyRepository = specialtyRepository;
        this.sectionRepository = sectionRepository;
        this.studentGroupRepository = studentGroupRepository;
        this.clubRepository = clubRepository;
        this.clubService = clubService;
    }


    /** GET /api/announcements */
    @GetMapping
    public ResponseEntity<?> getAll(@AuthenticationPrincipal UserDetails principal) {
        User user = userRepository.findByUsername(principal.getUsername())
                .orElseThrow(() -> new RuntimeException("User not found"));
        if (user.getRole() == UserRole.STUDENT)
            return ResponseEntity.ok(announcementService.getForStudent(user.getUserId()));
        if (user.getRole() == UserRole.TEACHER)
            return ResponseEntity.ok(announcementService.getForTeacher(user.getUserId()));
        if (user.getRole() == UserRole.DEVELOPER)
            return ResponseEntity.ok(announcementService.getForDeveloper());
        return ResponseEntity.ok(announcementService.getAll());
    }

    /** POST /api/announcements
     *  Permissions:
     *    - ADMIN, TEACHER  : full audience control (their existing rules apply)
     *    - STUDENT         : ONLY when audience=CLUB and they lead that club
     */
    @PostMapping
    public ResponseEntity<?> create(
            @AuthenticationPrincipal UserDetails principal,
            @RequestBody Map<String, Object> body) {
        User user = userRepository.findByUsername(principal.getUsername())
                .orElseThrow(() -> new RuntimeException("User not found"));

        if (user.getRole() == UserRole.STUDENT) {
            // Students may post ONLY club announcements, ONLY for clubs they lead.
            String audience = body.get("audience") == null ? null
                    : String.valueOf(body.get("audience")).toUpperCase(Locale.ROOT);
            Integer clubId = body.get("club_id") instanceof Number n ? n.intValue() : null;

            boolean clubPost = "CLUB".equals(audience) && clubId != null;
            if (!clubPost || !clubService.isLeaderOf(clubId, user.getUserId())) {
                return ResponseEntity.status(403).body(
                        Map.of("error", "Students can only post announcements to clubs they lead."));
            }
        }

        try {
            return ResponseEntity.status(201).body(
                    announcementService.create(user.getUserId(), body));
        } catch (SecurityException e) {
            return ResponseEntity.status(403).body(Map.of("error", e.getMessage()));
        } catch (RuntimeException e) {
            return ResponseEntity.badRequest().body(Map.of("error", e.getMessage()));
        }
    }

    /**
     * GET /api/announcements/audience-options
     * Returns the lookup tables needed to build the cascading audience picker
     * (Specialty -> Section -> Group), plus the clubs the caller can post to.
     *
     * Students get the lookup arrays empty — they can only post to clubs they lead,
     * which is returned in `clubs_i_lead`.
     */
    @GetMapping("/audience-options")
    public ResponseEntity<?> audienceOptions(@AuthenticationPrincipal UserDetails principal) {
        User user = userRepository.findByUsername(principal.getUsername())
                .orElseThrow(() -> new RuntimeException("User not found"));

        boolean isStudent = user.getRole() == UserRole.STUDENT;

        List<Map<String, Object>> specialties = isStudent ? List.of()
                : specialtyRepository.findByIsDeletedFalse().stream()
                        .map(s -> {
                            Map<String, Object> m = new LinkedHashMap<>();
                            m.put("specialty_id", s.getSpecialtyId());
                            m.put("name", s.getName());
                            return m;
                        })
                        .collect(Collectors.toList());

        List<Map<String, Object>> sections = isStudent ? List.of()
                : sectionRepository.findByIsDeletedFalse().stream()
                        .map(s -> {
                            Map<String, Object> m = new LinkedHashMap<>();
                            m.put("section_id", s.getSectionId());
                            m.put("name", s.getName());
                            m.put("specialty_id",
                                    s.getSpecialty() != null ? s.getSpecialty().getSpecialtyId() : null);
                            return m;
                        })
                        .collect(Collectors.toList());

        List<Map<String, Object>> groups = isStudent ? List.of()
                : studentGroupRepository.findByIsDeletedFalse().stream()
                        .map(g -> {
                            Map<String, Object> m = new LinkedHashMap<>();
                            m.put("group_id", g.getGroupId());
                            m.put("group_number", g.getGroupNumber());
                            m.put("section_id",
                                    g.getSection() != null ? g.getSection().getSectionId() : null);
                            return m;
                        })
                        .collect(Collectors.toList());

        // Clubs the caller may post to.
        // - ADMIN can post to any club.
        // - TEACHER cannot author club posts (per spec: posts come from leader),
        //   so we return empty for them.
        // - STUDENT (who is also a club leader) can post to clubs they lead.
        List<Map<String, Object>> clubsForCaller;
        if (user.getRole() == UserRole.ADMIN) {
            clubsForCaller = clubRepository.findByDeletedFalse().stream()
                    .map(c -> {
                        Map<String, Object> m = new LinkedHashMap<>();
                        m.put("club_id", c.getClubId());
                        m.put("name", c.getName());
                        return m;
                    })
                    .collect(Collectors.toList());
        } else if (isStudent) {
            clubsForCaller = clubService.myLedClubs(user.getUserId()).stream()
                    .map(c -> {
                        Map<String, Object> m = new LinkedHashMap<>();
                        m.put("club_id", c.get("club_id"));
                        m.put("name", c.get("name"));
                        return m;
                    })
                    .collect(Collectors.toList());
        } else {
            clubsForCaller = List.of();
        }

        return ResponseEntity.ok(Map.of(
                "specialties", specialties,
                "sections",    sections,
                "groups",      groups,
                "clubs",       clubsForCaller
        ));
    }

    /** POST /api/announcements/{id}/read */
    @PostMapping("/{id}/read")
    public ResponseEntity<?> markRead(
            @PathVariable Integer id,
            @AuthenticationPrincipal UserDetails principal) {
        User user = userRepository.findByUsername(principal.getUsername())
                .orElseThrow(() -> new RuntimeException("User not found"));

        boolean alreadyRead = announcementReadRepo
                .existsByAnnouncementAnnouncementIdAndUserUserId(id, user.getUserId());

        if (!alreadyRead) {
            var announcement = announcementRepo.findById(id)
                    .orElseThrow(() -> new RuntimeException("Announcement not found"));

            AnnouncementRead ar = new AnnouncementRead();
            ar.setAnnouncement(announcement);
            ar.setUser(user);
            ar.setReadAt(LocalDateTime.now());
            announcementReadRepo.save(ar);
        }

        return ResponseEntity.ok(Map.of("ok", true));
    }

    /**
     * PUT /api/announcements/{id}
     * Edit title / message / is_pinned. Author or admin only.
     * Students who are club leaders may edit their own club posts.
     */
    @PutMapping("/{id}")
    public ResponseEntity<?> update(
            @PathVariable Integer id,
            @AuthenticationPrincipal UserDetails principal,
            @RequestBody Map<String, Object> body) {
        User user = userRepository.findByUsername(principal.getUsername())
                .orElseThrow(() -> new RuntimeException("User not found"));

        try {
            return ResponseEntity.ok(announcementService.update(id, user.getUserId(), body));
        } catch (SecurityException e) {
            return ResponseEntity.status(403).body(Map.of("error", e.getMessage()));
        } catch (RuntimeException e) {
            return ResponseEntity.badRequest().body(Map.of("error", e.getMessage()));
        }
    }

    /**
     * DELETE /api/announcements/{id}
     * Author or admin only.
     */
    @DeleteMapping("/{id}")
    public ResponseEntity<?> delete(
            @PathVariable Integer id,
            @AuthenticationPrincipal UserDetails principal) {
        User user = userRepository.findByUsername(principal.getUsername())
                .orElseThrow(() -> new RuntimeException("User not found"));

        try {
            announcementService.delete(id, user.getUserId());
            return ResponseEntity.ok(Map.of("ok", true));
        } catch (SecurityException e) {
            return ResponseEntity.status(403).body(Map.of("error", e.getMessage()));
        } catch (RuntimeException e) {
            return ResponseEntity.badRequest().body(Map.of("error", e.getMessage()));
        }
    }
}
