package com.university.backend.service;

import com.university.backend.dto.response.*;
import com.university.backend.entity.*;
import com.university.backend.enums.UserRole;
import com.university.backend.enums.AcademicRank;
import com.university.backend.repository.*;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDateTime;
import java.util.*;
import java.util.stream.Collectors;

@Service
public class AdminService {

    private final UserRepository userRepository;
    private final StudentProfileRepository studentProfileRepository;
    private final StudentGroupRepository studentGroupRepository;
    private final TeacherProfileRepository teacherProfileRepository;
    private final TimetableRepository timetableRepository;
    private final SpecialtyRepository specialtyRepository;
    private final SectionRepository sectionRepository;
    private final RoomRepository roomRepository;
    private final ModuleRepository moduleRepository;
    private final BCryptPasswordEncoder passwordEncoder;

    public AdminService(UserRepository userRepository, StudentProfileRepository studentProfileRepository, StudentGroupRepository studentGroupRepository, TeacherProfileRepository teacherProfileRepository, TimetableRepository timetableRepository, SpecialtyRepository specialtyRepository, SectionRepository sectionRepository, RoomRepository roomRepository, ModuleRepository moduleRepository, BCryptPasswordEncoder passwordEncoder) {
        this.userRepository = userRepository;
        this.studentProfileRepository = studentProfileRepository;
        this.studentGroupRepository = studentGroupRepository;
        this.teacherProfileRepository = teacherProfileRepository;
        this.timetableRepository = timetableRepository;
        this.specialtyRepository = specialtyRepository;
        this.sectionRepository = sectionRepository;
        this.roomRepository = roomRepository;
        this.moduleRepository = moduleRepository;
        this.passwordEncoder = passwordEncoder;
    }


    public AdminStatsResponse getStats() {
        long students = userRepository.findByRole(UserRole.STUDENT).stream().filter(User::isActive).count();
        long teachers = userRepository.findByRole(UserRole.TEACHER).stream().filter(User::isActive).count();
        long sections = sectionRepository.findByIsDeletedFalse().size();
        long modules  = moduleRepository.findByIsDeletedFalse().size();
        long active   = userRepository.findByDeletedFalse().stream().filter(User::isActive).count();
        return AdminStatsResponse.builder()
                .totalStudents(students).totalTeachers(teachers)
                .totalModules(modules).totalSections(sections).activeUsers(active)
                .activeCourses(modules)
                .build();
    }

    @Transactional(readOnly = true)
    public List<UserResponse> getUsers(String role, String search) {
        List<User> users;
        if (role != null && !role.isBlank()) {
            try { users = userRepository.findByRole(UserRole.valueOf(role.toUpperCase())); }
            catch (IllegalArgumentException e) { users = userRepository.findByDeletedFalse(); }
        } else {
            users = userRepository.findByDeletedFalse();
        }
        if (search != null && !search.isBlank()) {
            String q = search.toLowerCase();
            users = users.stream()
                    .filter(u -> (u.getFullName() != null && u.getFullName().toLowerCase().contains(q))
                            || u.getUsername().toLowerCase().contains(q)
                            || u.getEmail().toLowerCase().contains(q))
                    .collect(Collectors.toList());
        }
        return users.stream().map(this::mapUser).collect(Collectors.toList());
    }

    /**
     * Create a user and, when the role is STUDENT or TEACHER, the matching
     * profile row in the same transaction.
     *
     * For STUDENT, the body may optionally include any of:
     *   section_id, group_id, student_id_number, enrollment_status, is_delegate
     * For TEACHER, the body may optionally include any of:
     *   department, research_area, office_location, office_number,
     *   personal_website, bio_extended, academic_rank
     *
     * If the optional fields are omitted, a profile row is still created
     * (so the data model stays consistent) and the admin can fill it in
     * later via PUT /api/admin/students/{id}/profile or
     * PUT /api/admin/teachers/{id}/profile.
     */
    @Transactional
    public UserResponse createUser(Map<String, Object> body) {
        UserRole role = UserRole.valueOf(((String) body.get("role")).toUpperCase());

        User u = User.builder()
                .username((String) body.get("username"))
                .email((String) body.get("email"))
                .fullName((String) body.get("full_name"))
                .passwordHash(passwordEncoder.encode((String) body.getOrDefault("password", "changeme")))
                .role(role)
                .active(true)
                .createdAt(LocalDateTime.now())
                .updatedAt(LocalDateTime.now())
                .build();
        userRepository.save(u);

        // Create the matching profile row, populating any fields the admin
        // sent in the same request. This way an admin can place a student
        // into a section in one shot instead of two API calls.
        if (role == UserRole.STUDENT) {
            createStudentProfileFor(u, body);
        } else if (role == UserRole.TEACHER) {
            createTeacherProfileFor(u, body);
        }
        // ADMIN and DEVELOPER don't need a profile.

        return mapUser(u);
    }

    /** Build a fresh StudentProfile from optional fields in `body`. */
    private void createStudentProfileFor(User user, Map<String, Object> body) {
        // @MapsId on StudentProfile.user means userId is derived from the User
        // relationship. Setting userId manually races with @MapsId and triggers
        // "null identifier" errors on save. Just attach the user.
        StudentProfile sp = new StudentProfile();
        sp.setUser(user);

        Integer sectionId = toIntOrNull(body.get("section_id"));
        if (sectionId != null) {
            Section sec = sectionRepository.findById(sectionId)
                    .orElseThrow(() -> new RuntimeException("Section not found: " + sectionId));
            sp.setSection(sec);
        }
        Integer groupId = toIntOrNull(body.get("group_id"));
        if (groupId != null) {
            StudentGroup grp = studentGroupRepository.findById(groupId)
                    .orElseThrow(() -> new RuntimeException("Group not found: " + groupId));
            // If both section_id and group_id were given, sanity-check the link.
            if (sp.getSection() != null
                    && grp.getSection() != null
                    && !sp.getSection().getSectionId().equals(grp.getSection().getSectionId())) {
                throw new RuntimeException("Group " + groupId
                        + " does not belong to section " + sp.getSection().getSectionId());
            }
            sp.setGroup(grp);
        }
        if (body.containsKey("student_id_number")) {
            sp.setStudentIdNumber((String) body.get("student_id_number"));
        }
        if (body.containsKey("enrollment_status")) {
            sp.setEnrollmentStatus((String) body.get("enrollment_status"));
        } else {
            sp.setEnrollmentStatus("ACTIVE");
        }
        if (body.containsKey("is_delegate")) {
            sp.setDelegate(Boolean.TRUE.equals(body.get("is_delegate")));
        }
        studentProfileRepository.save(sp);
    }

    /** Build a fresh TeacherProfile from optional fields in `body`. */
    private void createTeacherProfileFor(User user, Map<String, Object> body) {
        // Same @MapsId rule as StudentProfile — let Hibernate derive userId.
        TeacherProfile tp = new TeacherProfile();
        tp.setUser(user);
        if (body.containsKey("department"))       tp.setDepartment((String) body.get("department"));
        if (body.containsKey("research_area"))    tp.setResearchArea((String) body.get("research_area"));
        if (body.containsKey("office_location"))  tp.setOfficeLocation((String) body.get("office_location"));
        if (body.containsKey("office_number"))    tp.setOfficeNumber((String) body.get("office_number"));
        if (body.containsKey("personal_website")) tp.setPersonalWebsite((String) body.get("personal_website"));
        if (body.containsKey("bio_extended"))     tp.setBioExtended((String) body.get("bio_extended"));
        if (body.containsKey("academic_rank")) {
            try {
                tp.setAcademicRank(AcademicRank.valueOf(
                        ((String) body.get("academic_rank")).toUpperCase()));
            } catch (IllegalArgumentException e) {
                throw new RuntimeException("Invalid academic_rank. Must be PERMANENT or ADJUNCT.");
            }
        }
        // Field defaults to PERMANENT in the entity, so no else-branch needed.
        tp.setCreatedAt(LocalDateTime.now());
        tp.setUpdatedAt(LocalDateTime.now());
        teacherProfileRepository.save(tp);
    }

    @Transactional
    public UserResponse updateUser(Integer userId, Map<String, Object> body) {
        User u = userRepository.findById(userId)
                .orElseThrow(() -> new RuntimeException("User not found"));
        if (body.containsKey("full_name")) u.setFullName((String) body.get("full_name"));
        if (body.containsKey("email")) {
            // Always store lowercase. The reset and login flows look up emails
            // normalised to lowercase, so a mixed-case admin update would
            // silently lock the user out of those paths. See AuthService.register.
            String raw = (String) body.get("email");
            u.setEmail(raw == null ? null : raw.trim().toLowerCase());
        }
        if (body.containsKey("is_active")) u.setActive((Boolean) body.get("is_active"));

        // Admin-set "temporary" password. We BCrypt-encode just like create()
        // and AuthService.resetPassword(). An empty / whitespace-only value is
        // treated as "no change requested" — admins regularly save the edit
        // dialog without intending to reset the password.
        if (body.containsKey("password")) {
            Object raw = body.get("password");
            String newPassword = raw == null ? null : raw.toString();
            if (newPassword != null && !newPassword.trim().isEmpty()) {
                u.setPasswordHash(passwordEncoder.encode(newPassword));
            }
        }

        u.setUpdatedAt(LocalDateTime.now());
        return mapUser(userRepository.save(u));
    }

    @Transactional
    public void softDeleteUser(Integer userId, Integer deletedBy) {
        User u = userRepository.findById(userId)
                .orElseThrow(() -> new RuntimeException("User not found"));
        u.setDeleted(true);
        u.setDeletedAt(LocalDateTime.now());
        u.setDeletedBy(deletedBy);
        u.setActive(false);
        userRepository.save(u);
    }

    public List<Map<String, Object>> getSpecialties() {
        return specialtyRepository.findByIsDeletedFalse().stream().map(s -> {
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("specialty_id", s.getSpecialtyId());
            m.put("name", s.getName());
            m.put("created_at", s.getCreatedAt());
            return m;
        }).collect(Collectors.toList());
    }

    @Transactional
    public Map<String, Object> createSpecialty(Map<String, Object> body) {
        Specialty s = new Specialty();
        s.setName((String) body.get("name"));
        s.setCreatedAt(LocalDateTime.now());
        s.setUpdatedAt(LocalDateTime.now());
        specialtyRepository.save(s);
        Map<String, Object> r = new LinkedHashMap<>();
        r.put("specialty_id", s.getSpecialtyId()); r.put("name", s.getName());
        return r;
    }

    public List<Map<String, Object>> getSections() {
        return sectionRepository.findByIsDeletedFalse().stream().map(s -> {
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("section_id", s.getSectionId());
            m.put("name", s.getName());
            m.put("specialty_id", s.getSpecialty() != null ? s.getSpecialty().getSpecialtyId() : null);
            m.put("specialty_name", s.getSpecialty() != null ? s.getSpecialty().getName() : null);
            m.put("year_label", s.getYear() != null ? s.getYear().getLabel() : null);
            m.put("study_year", s.getStudyYear());
            return m;
        }).collect(Collectors.toList());
    }

    public List<Map<String, Object>> getRooms() {
        return roomRepository.findByIsDeletedFalse().stream().map(r -> {
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("room_id", r.getRoomId());
            m.put("name", r.getName());
            m.put("room_type", r.getRoomType());
            m.put("capacity", r.getCapacity());
            return m;
        }).collect(Collectors.toList());
    }

    /**
     * List student groups, optionally filtered by section.
     * Pass null to get every (non-deleted) group; pass a sectionId to get
     * only the groups inside that section — handy for the admin form's
     * cascading "section -> group" dropdown.
     */
    public List<Map<String, Object>> getGroups(Integer sectionId) {
        List<StudentGroup> groups = (sectionId != null)
                ? studentGroupRepository.findBySectionSectionId(sectionId)
                : studentGroupRepository.findByIsDeletedFalse();
        return groups.stream().map(g -> {
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("group_id",     g.getGroupId());
            m.put("name",         g.getName());
            m.put("section_id",   g.getSection() != null ? g.getSection().getSectionId() : null);
            m.put("section_name", g.getSection() != null ? g.getSection().getName()      : null);
            return m;
        }).collect(Collectors.toList());
    }

    @Transactional
    public Map<String, Object> createGroup(Map<String, Object> body) {
        StudentGroup g = new StudentGroup();
        Integer sectionId = ((Number) body.get("section_id")).intValue();
        Section sec = sectionRepository.findById(sectionId)
                .orElseThrow(() -> new RuntimeException("Section not found: " + sectionId));
        g.setSection(sec);
        g.setGroupNumber(((Number) body.getOrDefault("group_number", 1)).intValue());
        g.setCreatedAt(java.time.LocalDateTime.now());
        g.setUpdatedAt(java.time.LocalDateTime.now());
        studentGroupRepository.save(g);
        Map<String, Object> res = new LinkedHashMap<>();
        res.put("group_id",    g.getGroupId());
        res.put("name",        g.getName());
        res.put("section_id",  sec.getSectionId());
        res.put("section_name", sec.getName());
        return res;
    }

    @Transactional
    public void deleteGroup(Integer groupId) {
        StudentGroup g = studentGroupRepository.findById(groupId)
                .orElseThrow(() -> new RuntimeException("Group not found: " + groupId));
        // Soft-delete: unlink students from this group first
        studentProfileRepository.findAll().stream()
                .filter(sp -> sp.getGroup() != null && sp.getGroup().getGroupId().equals(groupId))
                .forEach(sp -> { sp.setGroup(null); studentProfileRepository.save(sp); });
        g.setDeleted(true);
        g.setDeletedAt(java.time.LocalDateTime.now());
        studentGroupRepository.save(g);
    }

    @Transactional
    public Map<String, Object> createRoom(Map<String, Object> body) {
        Room r = new Room();
        r.setName((String) body.get("name"));
        r.setRoomType((String) body.getOrDefault("room_type", "CLASSROOM"));
        r.setCapacity(((Number) body.getOrDefault("capacity", 30)).intValue());
        r.setCreatedAt(LocalDateTime.now());
        r.setUpdatedAt(LocalDateTime.now());
        roomRepository.save(r);
        Map<String, Object> res = new LinkedHashMap<>();
        res.put("room_id", r.getRoomId()); res.put("name", r.getName());
        res.put("room_type", r.getRoomType()); res.put("capacity", r.getCapacity());
        return res;
    }

    // ───────────────────────────────────────────────────────────────────────
    // STUDENT PROFILE MANAGEMENT
    // These endpoints let an admin look up, place, and update a student's
    // academic profile (which section / group they belong to, their student
    // ID number, enrollment status, and whether they are the class delegate).
    // ───────────────────────────────────────────────────────────────────────

    /**
     * GET /api/admin/students/{userId}/profile
     *
     * For users created before the auto-create-profile fix, no row exists yet.
     * Rather than 500-ing, we return a stub profile pointing back to the user
     * so the admin form can still load and let the admin fill things in.
     *
     * Marked @Transactional so the User proxy on StudentProfile.user can be
     * lazily loaded inside mapStudentProfile without a "no Session" error.
     */
    @Transactional(readOnly = true)
    public Map<String, Object> getStudentProfile(Integer userId) {
        return studentProfileRepository.findByUserUserId(userId)
                .map(this::mapStudentProfile)
                .orElseGet(() -> {
                    User user = userRepository.findById(userId)
                            .orElseThrow(() -> new RuntimeException("User not found: " + userId));
                    if (user.getRole() != UserRole.STUDENT) {
                        throw new RuntimeException("User " + userId + " is not a STUDENT");
                    }
                    return emptyStudentProfile(user);
                });
    }

    private Map<String, Object> emptyStudentProfile(User user) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("user_id",            user.getUserId());
        m.put("full_name",          user.getFullName());
        m.put("username",           user.getUsername());
        m.put("email",              user.getEmail());
        m.put("student_id_number",  null);
        m.put("enrollment_status",  "ACTIVE");
        m.put("is_delegate",        false);
        m.put("section_id",         null);
        m.put("section_name",       null);
        m.put("group_id",           null);
        m.put("group_name",         null);
        return m;
    }

    /** GET /api/admin/students/by-id-number/{studentIdNumber} */
    public Map<String, Object> findStudentByIdNumber(String studentIdNumber) {
        StudentProfile sp = studentProfileRepository.findByStudentIdNumber(studentIdNumber)
                .orElseThrow(() -> new RuntimeException("No student with ID number " + studentIdNumber));
        return mapStudentProfile(sp);
    }

    /**
     * PUT /api/admin/students/{userId}/profile
     * Body may contain any of:
     *   { section_id, group_id, student_id_number, enrollment_status, is_delegate }
     * Each field is optional; only provided fields are updated.
     * If a profile does not yet exist for this user, one is created
     * (so admins can place a freshly-created student into a section).
     */
    @Transactional
    public Map<String, Object> updateStudentProfile(Integer userId, Map<String, Object> body) {
        User user = userRepository.findById(userId)
                .orElseThrow(() -> new RuntimeException("User not found: " + userId));
        if (user.getRole() != UserRole.STUDENT) {
            throw new RuntimeException("User " + userId + " is not a STUDENT");
        }

        StudentProfile sp = studentProfileRepository.findByUserUserId(userId)
                .orElseGet(() -> {
                    // With @MapsId, the userId column is derived from user.userId
                    // automatically — do NOT setUserId() manually or Hibernate
                    // gets confused about which is the source of truth.
                    StudentProfile fresh = new StudentProfile();
                    fresh.setUser(user);
                    return fresh;
                });

        if (body.containsKey("section_id")) {
            Integer sectionId = toIntOrNull(body.get("section_id"));
            if (sectionId == null) {
                sp.setSection(null);
            } else {
                Section sec = sectionRepository.findById(sectionId)
                        .orElseThrow(() -> new RuntimeException("Section not found: " + sectionId));
                sp.setSection(sec);
                // Clear group if the previous group belongs to a different section
                if (sp.getGroup() != null
                        && sp.getGroup().getSection() != null
                        && !sec.getSectionId().equals(sp.getGroup().getSection().getSectionId())) {
                    sp.setGroup(null);
                }
            }
        }

        if (body.containsKey("group_id")) {
            Integer groupId = toIntOrNull(body.get("group_id"));
            if (groupId == null) {
                sp.setGroup(null);
            } else {
                StudentGroup grp = studentGroupRepository.findById(groupId)
                        .orElseThrow(() -> new RuntimeException("Group not found: " + groupId));
                // Sanity check: group must belong to the student's section if one is set
                if (sp.getSection() != null
                        && grp.getSection() != null
                        && !sp.getSection().getSectionId().equals(grp.getSection().getSectionId())) {
                    throw new RuntimeException("Group " + groupId
                            + " does not belong to section " + sp.getSection().getSectionId());
                }
                sp.setGroup(grp);
            }
        }

        if (body.containsKey("student_id_number")) {
            sp.setStudentIdNumber((String) body.get("student_id_number"));
        }
        if (body.containsKey("enrollment_status")) {
            sp.setEnrollmentStatus((String) body.get("enrollment_status"));
        }
        if (body.containsKey("is_delegate")) {
            boolean wantsDelegate = Boolean.TRUE.equals(body.get("is_delegate"));
            // Enforce "one delegate per group": if promoting this student,
            // demote any existing delegate in the same group first.
            if (wantsDelegate && sp.getGroup() != null) {
                studentProfileRepository.findAll().stream()
                        .filter(other -> other.isDelegate())
                        .filter(other -> other.getGroup() != null
                                && other.getGroup().getGroupId().equals(sp.getGroup().getGroupId()))
                        .filter(other -> !other.getUserId().equals(userId))
                        .forEach(other -> {
                            other.setDelegate(false);
                            studentProfileRepository.save(other);
                        });
            }
            sp.setDelegate(wantsDelegate);
        }

        studentProfileRepository.save(sp);
        return mapStudentProfile(sp);
    }

    private Map<String, Object> mapStudentProfile(StudentProfile sp) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("user_id",            sp.getUserId());
        m.put("full_name",          sp.getUser() != null ? sp.getUser().getFullName() : null);
        m.put("username",           sp.getUser() != null ? sp.getUser().getUsername() : null);
        m.put("email",              sp.getUser() != null ? sp.getUser().getEmail() : null);
        m.put("student_id_number",  sp.getStudentIdNumber());
        m.put("enrollment_status",  sp.getEnrollmentStatus());
        m.put("is_delegate",        sp.isDelegate());
        m.put("section_id",         sp.getSection() != null ? sp.getSection().getSectionId() : null);
        m.put("section_name",       sp.getSection() != null ? sp.getSection().getName() : null);
        m.put("group_id",           sp.getGroup()   != null ? sp.getGroup().getGroupId()   : null);
        m.put("group_name",         sp.getGroup()   != null ? sp.getGroup().getName()      : null);
        return m;
    }

    // ───────────────────────────────────────────────────────────────────────
    // TEACHER PROFILE MANAGEMENT
    // Mirror of the student methods above. The optional metadata fields
    // (department, office_location, academic_rank, etc.) can be edited
    // here separately from the user account itself.
    // ───────────────────────────────────────────────────────────────────────

    /**
     * GET /api/admin/teachers/{userId}/profile
     * Returns an empty placeholder if no profile row exists yet (for legacy
     * users created before the auto-create-profile fix).
     */
    @Transactional(readOnly = true)
    public Map<String, Object> getTeacherProfile(Integer userId) {
        return teacherProfileRepository.findByUserUserId(userId)
                .map(this::mapTeacherProfile)
                .orElseGet(() -> {
                    User user = userRepository.findById(userId)
                            .orElseThrow(() -> new RuntimeException("User not found: " + userId));
                    if (user.getRole() != UserRole.TEACHER) {
                        throw new RuntimeException("User " + userId + " is not a TEACHER");
                    }
                    return emptyTeacherProfile(user);
                });
    }

    private Map<String, Object> emptyTeacherProfile(User user) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("user_id",          user.getUserId());
        m.put("full_name",        user.getFullName());
        m.put("username",         user.getUsername());
        m.put("email",            user.getEmail());
        m.put("department",       null);
        m.put("research_area",    null);
        m.put("office_location",  null);
        m.put("office_number",    null);
        m.put("personal_website", null);
        m.put("bio_extended",     null);
        m.put("academic_rank",    "PERMANENT");
        return m;
    }

    /**
     * PUT /api/admin/teachers/{userId}/profile
     * Body may contain any of:
     *   { department, research_area, office_location, office_number,
     *     personal_website, bio_extended, academic_rank }
     * If no row exists yet, one is created (mirrors student behavior).
     */
    @Transactional
    public Map<String, Object> updateTeacherProfile(Integer userId, Map<String, Object> body) {
        User user = userRepository.findById(userId)
                .orElseThrow(() -> new RuntimeException("User not found: " + userId));
        if (user.getRole() != UserRole.TEACHER) {
            throw new RuntimeException("User " + userId + " is not a TEACHER");
        }

        TeacherProfile tp = teacherProfileRepository.findByUserUserId(userId)
                .orElseGet(() -> {
                    // @MapsId derives userId from user — don't set it manually.
                    TeacherProfile fresh = new TeacherProfile();
                    fresh.setUser(user);
                    fresh.setCreatedAt(LocalDateTime.now());
                    return fresh;
                });

        if (body.containsKey("department"))       tp.setDepartment((String) body.get("department"));
        if (body.containsKey("research_area"))    tp.setResearchArea((String) body.get("research_area"));
        if (body.containsKey("office_location"))  tp.setOfficeLocation((String) body.get("office_location"));
        if (body.containsKey("office_number"))    tp.setOfficeNumber((String) body.get("office_number"));
        if (body.containsKey("personal_website")) tp.setPersonalWebsite((String) body.get("personal_website"));
        if (body.containsKey("bio_extended"))     tp.setBioExtended((String) body.get("bio_extended"));
        if (body.containsKey("academic_rank")) {
            try {
                tp.setAcademicRank(AcademicRank.valueOf(
                        ((String) body.get("academic_rank")).toUpperCase()));
            } catch (IllegalArgumentException e) {
                throw new RuntimeException("Invalid academic_rank. Must be PERMANENT or ADJUNCT.");
            }
        }
        tp.setUpdatedAt(LocalDateTime.now());
        teacherProfileRepository.save(tp);
        return mapTeacherProfile(tp);
    }

    private Map<String, Object> mapTeacherProfile(TeacherProfile tp) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("user_id",          tp.getUserId());
        m.put("full_name",        tp.getUser() != null ? tp.getUser().getFullName() : null);
        m.put("username",         tp.getUser() != null ? tp.getUser().getUsername() : null);
        m.put("email",            tp.getUser() != null ? tp.getUser().getEmail()    : null);
        m.put("department",       tp.getDepartment());
        m.put("research_area",    tp.getResearchArea());
        m.put("office_location",  tp.getOfficeLocation());
        m.put("office_number",    tp.getOfficeNumber());
        m.put("personal_website", tp.getPersonalWebsite());
        m.put("bio_extended",     tp.getBioExtended());
        m.put("academic_rank",    tp.getAcademicRank() != null ? tp.getAcademicRank().name() : null);
        return m;
    }

    // ───────────────────────────────────────────────────────────────────────
    // TEACHING LOAD
    // What modules / sections / groups does a teacher actually handle?
    // The schema's source of truth for "who teaches what" is the timetable —
    // a teacher teaches a module when there's at least one slot pairing
    // them with it. We aggregate the slots into a flatter, friendlier shape.
    // ───────────────────────────────────────────────────────────────────────

    /** GET /api/admin/teachers/{userId}/teaching-load */
    public Map<String, Object> getTeachingLoad(Integer userId) {
        User user = userRepository.findById(userId)
                .orElseThrow(() -> new RuntimeException("User not found: " + userId));
        if (user.getRole() != UserRole.TEACHER) {
            throw new RuntimeException("User " + userId + " is not a TEACHER");
        }

        List<Timetable> slots = timetableRepository.findByTeacherUserId(userId);

        // Group by module_id so the response shows one row per module with
        // the sections/groups they teach it to and the session types.
        Map<Integer, Map<String, Object>> byModule = new LinkedHashMap<>();
        Set<Integer> distinctSectionIds = new LinkedHashSet<>();
        Set<Integer> distinctGroupIds   = new LinkedHashSet<>();

        for (Timetable t : slots) {
            if (t.getModule() == null) continue; // defensive — shouldn't happen
            Integer modId = t.getModule().getModuleId();
            Map<String, Object> entry = byModule.computeIfAbsent(modId, k -> {
                Map<String, Object> e = new LinkedHashMap<>();
                e.put("module_id",     modId);
                e.put("module_name",   t.getModule().getName());
                e.put("module_code",   t.getModule().getCode());
                e.put("sections",      new LinkedHashSet<Map<String, Object>>());
                e.put("groups",        new LinkedHashSet<Map<String, Object>>());
                e.put("session_types", new LinkedHashSet<String>());
                e.put("slot_count",    0);
                return e;
            });

            @SuppressWarnings("unchecked")
            Set<Map<String, Object>> sections = (Set<Map<String, Object>>) entry.get("sections");
            @SuppressWarnings("unchecked")
            Set<Map<String, Object>> groups   = (Set<Map<String, Object>>) entry.get("groups");
            @SuppressWarnings("unchecked")
            Set<String> sessionTypes          = (Set<String>) entry.get("session_types");

            if (t.getSection() != null) {
                Map<String, Object> s = new LinkedHashMap<>();
                s.put("section_id", t.getSection().getSectionId());
                s.put("section_name", t.getSection().getName());
                sections.add(s);
                distinctSectionIds.add(t.getSection().getSectionId());
            }
            if (t.getGroup() != null) {
                Map<String, Object> g = new LinkedHashMap<>();
                g.put("group_id", t.getGroup().getGroupId());
                g.put("group_name", t.getGroup().getName());
                groups.add(g);
                distinctGroupIds.add(t.getGroup().getGroupId());
            }
            if (t.getSessionType() != null) sessionTypes.add(t.getSessionType().name());
            entry.put("slot_count", ((Integer) entry.get("slot_count")) + 1);
        }

        Map<String, Object> result = new LinkedHashMap<>();
        result.put("user_id",          userId);
        result.put("full_name",        user.getFullName());
        result.put("modules",          new ArrayList<>(byModule.values()));
        result.put("total_slots",      slots.size());
        result.put("distinct_modules", byModule.size());
        result.put("distinct_sections", distinctSectionIds.size());
        result.put("distinct_groups",   distinctGroupIds.size());
        return result;
    }

    private static Integer toIntOrNull(Object o) {
        if (o == null) return null;
        if (o instanceof Number n) return n.intValue();
        String s = String.valueOf(o).trim();
        if (s.isEmpty() || "null".equalsIgnoreCase(s)) return null;
        try { return Integer.parseInt(s); } catch (NumberFormatException e) { return null; }
    }

    private UserResponse mapUser(User u) {
        UserResponse.Builder b = UserResponse.builder()
                .userId(u.getUserId()).username(u.getUsername()).fullName(u.getFullName())
                .email(u.getEmail()).role(u.getRole().name()).isActive(u.isActive())
                .profileImageUrl(u.getProfileImageUrl()).lastLoginAt(u.getLastLoginAt())
                .createdAt(u.getCreatedAt());

        // Attach student profile fields when the user is a STUDENT
        if (u.getRole() == UserRole.STUDENT) {
            studentProfileRepository.findByUserUserId(u.getUserId()).ifPresent(sp -> {
                b.studentIdNumber(sp.getStudentIdNumber());
                b.enrollmentStatus(sp.getEnrollmentStatus());
                b.isDelegate(sp.isDelegate());
                if (sp.getSection() != null) {
                    Section sec = sp.getSection();
                    b.sectionId(sec.getSectionId());
                    b.sectionName(sec.getName() != null ? sec.getName().trim() : null);
                    b.studyYear(sec.getStudyYear());
                    if (sec.getSpecialty() != null)
                        b.specialtyName(sec.getSpecialty().getName());
                }
                if (sp.getGroup() != null) {
                    b.groupId(sp.getGroup().getGroupId());
                    b.groupNumber(sp.getGroup().getGroupNumber());
                }
            });
        }

        return b.build();
    }
}
