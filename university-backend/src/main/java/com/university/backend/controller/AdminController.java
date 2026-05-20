package com.university.backend.controller;

import com.university.backend.entity.*;
import com.university.backend.enums.UserRole;
import com.university.backend.repository.*;
import com.university.backend.service.AdminService;
import com.university.backend.service.AuthService;
import com.university.backend.service.TeacherService;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.core.userdetails.UserDetails;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.*;

import java.time.LocalDateTime;
import java.util.*;
import java.util.stream.Collectors;

@RestController
@RequestMapping("/api/admin")
@PreAuthorize("hasAuthority('ADMIN')")
public class AdminController {

    private final AdminService               adminService;
    private final AuthService                authService;
    private final TeacherService             teacherService;
    private final UserRepository             userRepository;
    private final SectionRepository          sectionRepository;
    private final SpecialtyRepository        specialtyRepository;
    private final AcademicYearRepository     academicYearRepository;
    private final ModuleRepository           moduleRepository;
    private final CurriculumRepository       curriculumRepository;
    private final ModuleTeacherRepository    moduleTeacherRepository;
    private final StudentProfileRepository   studentProfileRepository;
    private final EnrollmentRepository       enrollmentRepository;

    public AdminController(AdminService adminService, AuthService authService,
                           TeacherService teacherService, UserRepository userRepository,
                           SectionRepository sectionRepository, SpecialtyRepository specialtyRepository,
                           AcademicYearRepository academicYearRepository, ModuleRepository moduleRepository,
                           CurriculumRepository curriculumRepository,
                           ModuleTeacherRepository moduleTeacherRepository,
                           StudentProfileRepository studentProfileRepository,
                           EnrollmentRepository enrollmentRepository) {
        this.adminService = adminService;
        this.authService = authService;
        this.teacherService = teacherService;
        this.userRepository = userRepository;
        this.sectionRepository = sectionRepository;
        this.specialtyRepository = specialtyRepository;
        this.academicYearRepository = academicYearRepository;
        this.moduleRepository = moduleRepository;
        this.curriculumRepository = curriculumRepository;
        this.moduleTeacherRepository = moduleTeacherRepository;
        this.studentProfileRepository = studentProfileRepository;
        this.enrollmentRepository = enrollmentRepository;
    }


    @GetMapping("/stats")
    public ResponseEntity<?> getStats() {
        return ResponseEntity.ok(adminService.getStats());
    }

    @GetMapping("/users")
    public ResponseEntity<?> getUsers(
            @RequestParam(defaultValue = "") String role,
            @RequestParam(defaultValue = "") String search) {
        return ResponseEntity.ok(adminService.getUsers(role, search));
    }

    @PostMapping("/users")
    public ResponseEntity<?> createUser(@RequestBody Map<String, Object> body) {
        return ResponseEntity.status(201).body(adminService.createUser(body));
    }

    @PutMapping("/users/{id}")
    public ResponseEntity<?> updateUser(@PathVariable Integer id,
                                        @RequestBody Map<String, Object> body) {
        return ResponseEntity.ok(adminService.updateUser(id, body));
    }

    @DeleteMapping("/users/{id}")
    public ResponseEntity<?> deleteUser(@PathVariable Integer id,
                                        @AuthenticationPrincipal UserDetails principal) {
        Integer adminId = userRepository.findByUsername(principal.getUsername())
                .map(User::getUserId).orElse(null);
        adminService.softDeleteUser(id, adminId);
        return ResponseEntity.ok(Map.of("ok", true));
    }

    /**
     * POST /api/admin/users/{id}/send-password-reset
     * Trigger a password-reset email for the given user. The admin's
     * authentication is the only auth needed here — the user receiving
     * the email still has to consume the link (and pass identity checks
     * on the reset page) to actually change their password.
     */
    @PostMapping("/users/{id}/send-password-reset")
    public ResponseEntity<?> sendPasswordReset(@PathVariable Integer id) {
        try {
            authService.requestPasswordResetByAdmin(id);
            return ResponseEntity.ok(Map.of(
                "ok", true,
                "message", "A password reset email has been sent to the user."
            ));
        } catch (RuntimeException e) {
            return ResponseEntity.badRequest().body(Map.of(
                "error", e.getMessage() != null ? e.getMessage() : "Could not send reset email."
            ));
        }
    }

    @GetMapping("/specialties")
    public ResponseEntity<?> getSpecialties() {
        return ResponseEntity.ok(adminService.getSpecialties());
    }

    @PostMapping("/specialties")
    public ResponseEntity<?> createSpecialty(@RequestBody Map<String, Object> body) {
        return ResponseEntity.status(201).body(adminService.createSpecialty(body));
    }

    @GetMapping("/sections")
    public ResponseEntity<?> getSections() {
        return ResponseEntity.ok(adminService.getSections());
    }

    /**
     * POST /api/admin/sections
     * ADDED — was missing; api.js calls this from admin-structure.html.
     * Body: { specialty_id, year_id, name, study_year? }
     * study_year = formation year within the degree (1 = 1st year, 2 = 2nd year, …)
     */
    @PostMapping("/sections")
    public ResponseEntity<?> createSection(@RequestBody Map<String, Object> body) {
        Integer specialtyId = (Integer) body.get("specialty_id");
        Integer yearId      = (Integer) body.get("year_id");
        String  name        = (String)  body.get("name");
        Integer studyYear   = body.get("study_year") != null ? toInt(body.get("study_year")) : null;

        if (specialtyId == null || yearId == null || name == null || name.isBlank()) {
            return ResponseEntity.badRequest()
                    .body(Map.of("error", "specialty_id, year_id and name are required"));
        }

        Specialty specialty = specialtyRepository.findById(specialtyId)
                .orElseThrow(() -> new RuntimeException("Specialty not found"));
        AcademicYear year = academicYearRepository.findById(yearId)
                .orElseThrow(() -> new RuntimeException("Academic year not found"));

        Section section = new Section();
        section.setSpecialty(specialty);
        section.setYear(year);
        section.setName(name.trim().substring(0, 1).toUpperCase()); // single letter
        section.setStudyYear(studyYear);
        section.setCreatedAt(LocalDateTime.now());
        section.setUpdatedAt(LocalDateTime.now());
        sectionRepository.save(section);

        return ResponseEntity.status(201).body(Map.of(
            "section_id",    section.getSectionId(),
            "name",          section.getName(),
            "specialty_id",  specialtyId,
            "year_id",       yearId,
            "study_year",    studyYear != null ? studyYear : ""
        ));
    }

    @GetMapping("/rooms")
    public ResponseEntity<?> getRooms() {
        return ResponseEntity.ok(adminService.getRooms());
    }

    /**
     * GET /api/admin/groups[?section_id=X]
     * Returns all groups, or only those in the given section. Used by the
     * admin user-creation form to populate the group dropdown after an
     * admin picks a section for a new student.
     */
    @GetMapping("/groups")
    public ResponseEntity<?> getGroups(
            @RequestParam(required = false, name = "section_id") Integer sectionId) {
        return ResponseEntity.ok(adminService.getGroups(sectionId));
    }

    @PostMapping("/groups")
    public ResponseEntity<?> createGroup(@RequestBody Map<String, Object> body) {
        return ResponseEntity.status(201).body(adminService.createGroup(body));
    }

    @DeleteMapping("/groups/{id}")
    public ResponseEntity<?> deleteGroup(@PathVariable Integer id) {
        adminService.deleteGroup(id);
        return ResponseEntity.noContent().build();
    }

    @PostMapping("/rooms")
    public ResponseEntity<?> createRoom(@RequestBody Map<String, Object> body) {
        return ResponseEntity.status(201).body(adminService.createRoom(body));
    }

    @GetMapping("/grades/module/{moduleId}")
    public ResponseEntity<?> getModuleGrades(@PathVariable Integer moduleId) {
        return ResponseEntity.ok(teacherService.getModuleGrades(moduleId));
    }

    // ── MODULE MANAGEMENT ──────────────────────────────────────────
    // These endpoints are called by api.js: admin.createModule / updateModule / deleteModule

    @PostMapping("/modules")
    public ResponseEntity<?> createModule(@RequestBody Map<String, Object> body) {
        com.university.backend.entity.Module m = new com.university.backend.entity.Module();
        if (body.get("name") != null)        m.setName((String) body.get("name"));
        if (body.get("code") != null)        m.setCode((String) body.get("code"));
        if (body.get("description") != null) m.setDescription((String) body.get("description"));
        if (body.get("credits") != null)     m.setCredits(toInt(body.get("credits")));
        if (body.get("coefficient") != null) m.setCoefficient(toInt(body.get("coefficient")));
        m.setCreatedAt(java.time.LocalDateTime.now());
        m.setUpdatedAt(java.time.LocalDateTime.now());
        moduleRepository.save(m);
        return ResponseEntity.status(201).body(Map.of(
            "module_id",   m.getModuleId(),
            "name",        m.getName(),
            "code",        m.getCode() != null ? m.getCode() : "",
            "credits",     m.getCredits() != null ? m.getCredits() : 0,
            "coefficient", m.getCoefficient() != null ? m.getCoefficient() : 1
        ));
    }

    @PutMapping("/modules/{id}")
    public ResponseEntity<?> updateModule(@PathVariable Integer id,
                                          @RequestBody Map<String, Object> body) {
        com.university.backend.entity.Module m = moduleRepository.findById(id)
                .orElseThrow(() -> new RuntimeException("Module not found: " + id));
        if (body.get("name") != null)        m.setName((String) body.get("name"));
        if (body.get("code") != null)        m.setCode((String) body.get("code"));
        if (body.get("description") != null) m.setDescription((String) body.get("description"));
        if (body.get("credits") != null)     m.setCredits(toInt(body.get("credits")));
        if (body.get("coefficient") != null) m.setCoefficient(toInt(body.get("coefficient")));
        m.setUpdatedAt(java.time.LocalDateTime.now());
        moduleRepository.save(m);
        return ResponseEntity.ok(Map.of(
            "module_id",   m.getModuleId(),
            "name",        m.getName(),
            "code",        m.getCode() != null ? m.getCode() : "",
            "credits",     m.getCredits() != null ? m.getCredits() : 0,
            "coefficient", m.getCoefficient() != null ? m.getCoefficient() : 1
        ));
    }

    @DeleteMapping("/modules/{id}")
    public ResponseEntity<?> deleteModule(@PathVariable Integer id) {
        com.university.backend.entity.Module m = moduleRepository.findById(id)
                .orElseThrow(() -> new RuntimeException("Module not found: " + id));
        m.setDeleted(true);
        m.setUpdatedAt(java.time.LocalDateTime.now());
        moduleRepository.save(m);
        return ResponseEntity.ok(Map.of("ok", true));
    }

    // ── CURRICULUM MAPPINGS ────────────────────────────────────────
    // A module can be taught in multiple specialties / semesters. These
    // endpoints let the admin manage that mapping. The list of mappings for
    // a module is already embedded in GET /api/modules — these are for
    // mutation only.

    /**
     * POST /api/admin/modules/{moduleId}/curriculum
     * Body: { specialty_id, semester, study_year?, year_id? }
     * study_year = formation year within the degree (1 = 1st year, 2 = 2nd year, …)
     * year_id defaults to the latest academic year if not provided.
     */
    @PostMapping("/modules/{moduleId}/curriculum")
    public ResponseEntity<?> addCurriculumMapping(
            @PathVariable Integer moduleId,
            @RequestBody Map<String, Object> body) {

        Integer specialtyId = body.get("specialty_id") != null ? toInt(body.get("specialty_id")) : null;
        Integer semester    = body.get("semester")     != null ? toInt(body.get("semester"))     : null;
        Integer studyYear   = body.get("study_year")   != null ? toInt(body.get("study_year"))   : null;
        Integer yearId      = body.get("year_id")      != null ? toInt(body.get("year_id"))      : null;

        if (specialtyId == null || semester == null) {
            return ResponseEntity.badRequest().body(
                    Map.of("error", "specialty_id and semester are required"));
        }
        if (semester != 1 && semester != 2) {
            return ResponseEntity.badRequest().body(
                    Map.of("error", "semester must be 1 or 2"));
        }

        com.university.backend.entity.Module module = moduleRepository.findById(moduleId)
                .orElseThrow(() -> new RuntimeException("Module not found: " + moduleId));
        Specialty specialty = specialtyRepository.findById(specialtyId)
                .orElseThrow(() -> new RuntimeException("Specialty not found: " + specialtyId));

        AcademicYear year = (yearId != null)
                ? academicYearRepository.findById(yearId)
                        .orElseThrow(() -> new RuntimeException("Academic year not found: " + yearId))
                : academicYearRepository.findTopByOrderByYearIdDesc()
                        .orElseThrow(() -> new RuntimeException(
                                "No academic year exists. Create one before adding curriculum entries."));

        // Idempotency — refuse to create a duplicate row (the DB has a unique
        // index on year_id+specialty_id+module_id but we want a friendlier error).
        if (curriculumRepository
                .existsByModuleModuleIdAndSpecialtySpecialtyIdAndAcademicYearYearIdAndSemester(
                        moduleId, specialtyId, year.getYearId(), semester)) {
            return ResponseEntity.status(409).body(
                    Map.of("error", "This module is already in that specialty/year/semester."));
        }

        Curriculum c = new Curriculum();
        c.setModule(module);
        c.setSpecialty(specialty);
        c.setAcademicYear(year);
        c.setSemester(semester);
        if (studyYear != null) c.setStudyYear(studyYear);
        // NOTE: uni_sys.curriculum has no created_at column — only updated_at.
        c.setUpdatedAt(LocalDateTime.now());
        curriculumRepository.save(c);

        Map<String, Object> resp = new java.util.LinkedHashMap<>();
        resp.put("curriculum_id",  c.getCurriculumId());
        resp.put("module_id",      moduleId);
        resp.put("specialty_id",   specialtyId);
        resp.put("specialty_name", specialty.getName());
        resp.put("year_id",        year.getYearId());
        resp.put("year_label",     year.getLabel());
        resp.put("semester",       semester);
        resp.put("study_year",     studyYear);
        return ResponseEntity.status(201).body(resp);
    }

    /** DELETE /api/admin/curriculum/{curriculumId} */
    @DeleteMapping("/curriculum/{curriculumId}")
    public ResponseEntity<?> deleteCurriculumMapping(@PathVariable Integer curriculumId) {
        if (!curriculumRepository.existsById(curriculumId)) {
            return ResponseEntity.status(404).body(
                    Map.of("error", "Curriculum entry not found: " + curriculumId));
        }
        curriculumRepository.deleteById(curriculumId);
        return ResponseEntity.ok(Map.of("ok", true));
    }

    // ── STUDENT PROFILE MANAGEMENT ─────────────────────────────────
    // Place a student into a section/group, set their student-ID number,
    // change enrollment status, or promote them to delegate.

    @GetMapping("/students/{userId}/profile")
    public ResponseEntity<?> getStudentProfile(@PathVariable Integer userId) {
        return ResponseEntity.ok(adminService.getStudentProfile(userId));
    }

    @GetMapping("/students/by-id-number/{studentIdNumber}")
    public ResponseEntity<?> findStudentByIdNumber(@PathVariable String studentIdNumber) {
        return ResponseEntity.ok(adminService.findStudentByIdNumber(studentIdNumber));
    }

    @PutMapping("/students/{userId}/profile")
    public ResponseEntity<?> updateStudentProfile(@PathVariable Integer userId,
                                                  @RequestBody Map<String, Object> body) {
        return ResponseEntity.ok(adminService.updateStudentProfile(userId, body));
    }

    // ── TEACHER PROFILE MANAGEMENT ─────────────────────────────────
    // Edit a teacher's department, office, academic rank, etc. The
    // "which modules they teach" question is answered separately by
    // the /teaching-load endpoint below — that data lives in the
    // timetable, not on the profile.

    @GetMapping("/teachers/{userId}/profile")
    public ResponseEntity<?> getTeacherProfile(@PathVariable Integer userId) {
        return ResponseEntity.ok(adminService.getTeacherProfile(userId));
    }

    @PutMapping("/teachers/{userId}/profile")
    public ResponseEntity<?> updateTeacherProfile(@PathVariable Integer userId,
                                                  @RequestBody Map<String, Object> body) {
        return ResponseEntity.ok(adminService.updateTeacherProfile(userId, body));
    }

    /**
     * GET /api/admin/teachers/{userId}/teaching-load
     * Aggregated view of which modules a teacher teaches and to which
     * sections / groups, derived from their timetable slots.
     */
    @GetMapping("/teachers/{userId}/teaching-load")
    public ResponseEntity<?> getTeachingLoad(@PathVariable Integer userId) {
        return ResponseEntity.ok(adminService.getTeachingLoad(userId));
    }

    // ── MODULE TEACHERS ────────────────────────────────────────────
    // Manages who teaches a module (CM/TD/TP) independently of the
    // scheduling layer. The timetable carries room/time/slot; this
    // table carries pedagogical responsibility.

    /**
     * GET /api/admin/modules/{moduleId}/module-teachers
     * Returns all teacher assignments for a module.
     */
    @GetMapping("/modules/{moduleId}/module-teachers")
    @Transactional(readOnly = true)
    public ResponseEntity<?> getModuleTeachers(@PathVariable Integer moduleId) {
        List<ModuleTeacher> rows = moduleTeacherRepository.findByModuleModuleId(moduleId);
        List<Map<String, Object>> result = rows.stream().map(mt -> {
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("id",           mt.getId());
            m.put("teacher_id",   mt.getTeacher().getUserId());
            m.put("teacher_name", mt.getTeacher().getFullName());
            m.put("session_type", mt.getSessionType());
            return m;
        }).collect(Collectors.toList());
        return ResponseEntity.ok(result);
    }

    /**
     * POST /api/admin/modules/{moduleId}/module-teachers
     * Body: { teacher_id, session_type }  (session_type defaults to "CM")
     */
    @PostMapping("/modules/{moduleId}/module-teachers")
    @Transactional
    public ResponseEntity<?> addModuleTeacher(@PathVariable Integer moduleId,
                                              @RequestBody Map<String, Object> body) {
        Integer teacherId   = toInt(body.get("teacher_id"));
        String  sessionType = body.getOrDefault("session_type", "CM").toString().toUpperCase();

        if (!List.of("CM", "TD", "TP").contains(sessionType)) {
            return ResponseEntity.badRequest()
                    .body(Map.of("error", "session_type must be CM, TD, or TP"));
        }

        com.university.backend.entity.Module module = moduleRepository.findById(moduleId)
                .orElseThrow(() -> new RuntimeException("Module not found: " + moduleId));
        User teacher = userRepository.findById(teacherId)
                .orElseThrow(() -> new RuntimeException("Teacher not found: " + teacherId));
        if (teacher.getRole() != UserRole.TEACHER) {
            return ResponseEntity.badRequest().body(Map.of("error", "User is not a TEACHER"));
        }

        if (moduleTeacherRepository.existsByModuleModuleIdAndTeacherUserIdAndSessionType(
                moduleId, teacherId, sessionType)) {
            return ResponseEntity.status(409).body(
                    Map.of("error", "This teacher is already assigned to that session type for this module."));
        }

        ModuleTeacher mt = new ModuleTeacher();
        mt.setModule(module);
        mt.setTeacher(teacher);
        mt.setSessionType(sessionType);
        mt.setCreatedAt(LocalDateTime.now());
        moduleTeacherRepository.save(mt);

        return ResponseEntity.status(201).body(Map.of(
            "id",           mt.getId(),
            "module_id",    moduleId,
            "teacher_id",   teacherId,
            "teacher_name", teacher.getFullName(),
            "session_type", sessionType
        ));
    }

    /**
     * DELETE /api/admin/modules/{moduleId}/module-teachers/{entryId}
     * Removes one teacher assignment row by its primary key.
     */
    @DeleteMapping("/modules/{moduleId}/module-teachers/{entryId}")
    @Transactional
    public ResponseEntity<?> removeModuleTeacher(@PathVariable Integer moduleId,
                                                  @PathVariable Integer entryId) {
        if (!moduleTeacherRepository.existsById(entryId)) {
            return ResponseEntity.status(404).body(Map.of("error", "Assignment not found: " + entryId));
        }
        moduleTeacherRepository.deleteById(entryId);
        return ResponseEntity.ok(Map.of("ok", true));
    }

    // ── ENROLL BY SPECIALTY ────────────────────────────────────────
    // Instead of pasting student IDs manually, the admin picks a
    // specialty (department). The system enrols every ACTIVE student
    // whose section belongs to that specialty automatically.

    /**
     * POST /api/admin/modules/{moduleId}/enroll-by-specialty
     * Body: { specialty_id, study_year?, semester? }
     *
     * Finds all StudentProfiles where section.specialty_id = specialty_id.
     * Optionally filters further by the curriculum entry's study_year and semester
     * (i.e. enroll only students in sections that match the formation year and semester
     * this module is taught in).
     *
     * Returns: { enrolled: [...], already_enrolled: [...], total_students }
     */
    @PostMapping("/modules/{moduleId}/enroll-by-specialty")
    @Transactional
    public ResponseEntity<?> enrollBySpecialty(@PathVariable Integer moduleId,
                                               @RequestBody Map<String, Object> body) {
        Integer specialtyId = body.get("specialty_id") != null ? toInt(body.get("specialty_id")) : null;
        Integer studyYear   = body.get("study_year")   != null ? toInt(body.get("study_year"))   : null;
        Integer semester    = body.get("semester")     != null ? toInt(body.get("semester"))     : null;

        if (specialtyId == null) {
            return ResponseEntity.badRequest().body(Map.of("error", "specialty_id is required"));
        }

        com.university.backend.entity.Module module = moduleRepository.findById(moduleId)
                .orElseThrow(() -> new RuntimeException("Module not found: " + moduleId));

        // Resolve academic year (always use the latest for new enrollments)
        AcademicYear year = academicYearRepository.findTopByOrderByYearIdDesc()
                .orElseThrow(() -> new RuntimeException("No academic year exists."));

        // Find all students in sections of this specialty.
        // If study_year is given, further restrict to sections whose curriculum
        // entry for this module has that study_year (and optionally semester).
        List<StudentProfile> profiles = studentProfileRepository
                .findBySectionSpecialtySpecialtyId(specialtyId)
                .stream()
                .filter(sp -> {
                    if (sp.getSection() == null) return false;
                    // If no study_year filter, include all
                    if (studyYear == null && semester == null) return true;
                    // Match against the curriculum entry for this module+specialty
                    return curriculumRepository
                            .findByModuleModuleIdAndSpecialtySpecialtyId(moduleId, specialtyId)
                            .stream()
                            .anyMatch(c ->
                                (studyYear == null || studyYear.equals(c.getStudyYear())) &&
                                (semester  == null || semester.equals(c.getSemester()))
                            );
                })
                .collect(Collectors.toList());

        List<Map<String, Object>> enrolled       = new ArrayList<>();
        List<Map<String, Object>> alreadyEnrolled = new ArrayList<>();

        for (StudentProfile sp : profiles) {
            User student = sp.getUser();
            if (student == null) continue;
            if (!"ACTIVE".equals(sp.getEnrollmentStatus())) continue;

            if (enrollmentRepository.existsByStudentUserIdAndModuleModuleId(
                    student.getUserId(), moduleId)) {
                alreadyEnrolled.add(Map.of(
                    "student_id", student.getUserId(),
                    "username",   student.getUsername()
                ));
            } else {
                Enrollment e = new Enrollment();
                e.setStudent(student);
                e.setModule(module);
                e.setAcademicYear(year);
                e.setEnrolledAt(LocalDateTime.now());
                e.setUpdatedAt(LocalDateTime.now());
                enrollmentRepository.save(e);

                enrolled.add(Map.of(
                    "student_id", student.getUserId(),
                    "username",   student.getUsername(),
                    "full_name",  student.getFullName() != null ? student.getFullName() : ""
                ));
            }
        }

        return ResponseEntity.ok(Map.of(
            "enrolled",          enrolled,
            "already_enrolled",  alreadyEnrolled,
            "total_students",    profiles.size()
        ));
    }

    private Integer toInt(Object val) {
        if (val instanceof Integer) return (Integer) val;
        return Integer.parseInt(val.toString());
    }
}
