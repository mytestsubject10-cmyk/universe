package com.university.backend.controller;

import com.university.backend.entity.Curriculum;
import com.university.backend.entity.Enrollment;
import com.university.backend.entity.Module;
import com.university.backend.entity.Section;
import com.university.backend.entity.StudentProfile;
import com.university.backend.entity.User;
import com.university.backend.enums.UserRole;
import com.university.backend.repository.*;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.core.userdetails.UserDetails;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.*;

import java.util.*;
import java.util.stream.Collectors;

@RestController
@RequestMapping("/api/modules")
public class ModuleController {

    private final ModuleRepository         moduleRepo;
    private final UserRepository           userRepo;
    private final EnrollmentRepository     enrollmentRepo;
    private final CourseResourceRepository resourceRepo;
    private final CurriculumRepository     curriculumRepo;
    private final StudentProfileRepository studentProfileRepo;

    public ModuleController(ModuleRepository moduleRepo, UserRepository userRepo, EnrollmentRepository enrollmentRepo, CourseResourceRepository resourceRepo, CurriculumRepository curriculumRepo, StudentProfileRepository studentProfileRepo) {
        this.moduleRepo = moduleRepo;
        this.userRepo = userRepo;
        this.enrollmentRepo = enrollmentRepo;
        this.resourceRepo = resourceRepo;
        this.curriculumRepo = curriculumRepo;
        this.studentProfileRepo = studentProfileRepo;
    }


    // ── GET /api/modules ────────────────────────────────────────
    @GetMapping
    @Transactional(readOnly = true)  // keep session open while we walk lazy associations
    public ResponseEntity<?> getAll(@AuthenticationPrincipal UserDetails principal) {
        User user = resolve(principal);

        if (user.getRole() == UserRole.STUDENT) {
            Integer specialtyId = resolveStudentSpecialtyId(user);
            List<Module> modules = enrollmentRepo.findByStudentUserId(user.getUserId())
                    .stream()
                    .map(Enrollment::getModule)
                    .filter(m -> !m.isDeleted())
                    .collect(Collectors.toList());
            return ResponseEntity.ok(modules.stream()
                    .map(m -> mapForStudent(m, specialtyId))
                    .collect(Collectors.toList()));
        }

        List<Module> modules = moduleRepo.findAll().stream()
                .filter(m -> !m.isDeleted())
                .collect(Collectors.toList());
        return ResponseEntity.ok(modules.stream().map(this::mapBasic).collect(Collectors.toList()));
    }

    // ── GET /api/modules/my ─────────────────────────────────────
    @GetMapping("/my")
    @Transactional(readOnly = true)
    public ResponseEntity<?> getMy(@AuthenticationPrincipal UserDetails principal) {
        User user = resolve(principal);

        if (user.getRole() == UserRole.STUDENT) {
            Integer specialtyId = resolveStudentSpecialtyId(user);
            List<Map<String, Object>> result = enrollmentRepo
                    .findByStudentUserId(user.getUserId())
                    .stream()
                    .filter(e -> !e.getModule().isDeleted())
                    .map(e -> mapForStudent(e.getModule(), specialtyId))
                    .collect(Collectors.toList());
            return ResponseEntity.ok(result);
        }

        return ResponseEntity.ok(
            moduleRepo.findAll().stream()
                .filter(m -> !m.isDeleted())
                .map(this::mapBasic)
                .collect(Collectors.toList())
        );
    }

    // ── GET /api/modules/{moduleId}/students ────────────────────
    /**
     * Roster of students enrolled in a module, with their group + section.
     * Used by the teacher Grade-Entry page to populate the "filter by group"
     * dropdown WITHOUT depending on the group_number field that lives in
     * GradeResponse (which only exists in recent builds).
     *
     * Visibility: teacher of the module, or any ADMIN/DEVELOPER.
     * Returns: list of { student_id, full_name, student_id_number,
     *                    group_id, group_number, section_id, section_name }
     */
    @GetMapping("/{moduleId}/students")
    @Transactional(readOnly = true)
    public ResponseEntity<?> getStudents(
            @PathVariable Integer moduleId,
            @AuthenticationPrincipal UserDetails principal) {

        User caller = resolve(principal);
        // Students aren't allowed to enumerate their classmates here.
        if (caller.getRole() == UserRole.STUDENT) {
            return ResponseEntity.status(403).body(Map.of("error","forbidden"));
        }

        List<Enrollment> rows = enrollmentRepo.findByModuleModuleId(moduleId);
        List<Map<String, Object>> out = new ArrayList<>();
        for (Enrollment e : rows) {
            User s = e.getStudent();
            if (s == null) continue;
            Map<String, Object> r = new LinkedHashMap<>();
            r.put("student_id",        s.getUserId());
            r.put("full_name",         s.getFullName());
            studentProfileRepo.findByUserUserId(s.getUserId()).ifPresent(p -> {
                r.put("student_id_number", p.getStudentIdNumber());
                if (p.getGroup() != null) {
                    r.put("group_id",     p.getGroup().getGroupId());
                    r.put("group_number", p.getGroup().getGroupNumber());
                    // group_name is the human-readable form ("Group 1") used
                    // by the QR-attendance page to compare against the slot's
                    // own group_name when inferring EARLY / LATE / PRESENT.
                    r.put("group_name",
                          p.getGroup().getGroupNumber() != null
                              ? "Group " + p.getGroup().getGroupNumber()
                              : null);
                }
                if (p.getSection() != null) {
                    r.put("section_id",   p.getSection().getSectionId());
                    r.put("section_name", p.getSection().getName());
                }
            });
            out.add(r);
        }
        return ResponseEntity.ok(out);
    }


    @GetMapping("/{moduleId}")
    @Transactional(readOnly = true)
    public ResponseEntity<?> getDetail(
            @PathVariable Integer moduleId,
            @AuthenticationPrincipal UserDetails principal) {

        User user = resolve(principal);
        Module module = moduleRepo.findById(moduleId)
                .orElseThrow(() -> new RuntimeException("Module not found"));

        Map<String, Object> detail = (user.getRole() == UserRole.STUDENT)
                ? mapForStudent(module, resolveStudentSpecialtyId(user))
                : mapBasic(module);

        List<Map<String, Object>> resources = resourceRepo
                .findByModuleModuleIdOrderByChapterNumberAscResourceOrderAsc(moduleId)
                .stream()
                .map(r -> {
                    Map<String, Object> rm = new LinkedHashMap<>();
                    rm.put("resource_id",    r.getResourceId());
                    rm.put("title",          r.getTitle());
                    rm.put("description",    r.getDescription() != null ? r.getDescription() : "");
                    rm.put("resource_type",  r.getResourceType() != null ? r.getResourceType().name() : "DOCUMENT");
                    rm.put("file_url",       r.getFileUrl() != null ? r.getFileUrl() : "");
                    rm.put("chapter_name",   r.getChapterName() != null ? r.getChapterName() : "");
                    rm.put("chapter_number", r.getChapterNumber() != null ? r.getChapterNumber() : 1);
                    rm.put("resource_order", r.getResourceOrder() != null ? r.getResourceOrder() : 1);
                    rm.put("uploaded_at",    r.getUploadedAt() != null ? r.getUploadedAt().toString() : "");
                    rm.put("is_public",      r.isPublic());
                    if (r.getTeacher() != null) {
                        rm.put("teacher_id",   r.getTeacher().getUserId());
                        rm.put("teacher_name", r.getTeacher().getFullName());
                    }
                    return rm;
                }).collect(Collectors.toList());

        detail.put("resources", resources);
        return ResponseEntity.ok(detail);
    }

    // ── helpers ─────────────────────────────────────────────────

    /**
     * Admin / teacher view of a module — includes the full curriculum array
     * (all specialty/semester pairings) and a representative top-level
     * `semester` (first curriculum row's value, or 1) so course-detail.html
     * can render the "S1 · Coefficient X" badge for any role, not just
     * students. mapForStudent later overwrites this with the
     * specialty-specific value.
     */
    private Map<String, Object> mapBasic(Module m) {
        Map<String, Object> map = new LinkedHashMap<>();
        map.put("module_id",   m.getModuleId());
        map.put("name",        m.getName());
        map.put("code",        m.getCode() != null ? m.getCode() : "");
        map.put("description", m.getDescription() != null ? m.getDescription() : "");
        map.put("credits",     m.getCredits() != null ? m.getCredits() : 0);
        map.put("coefficient", m.getCoefficient() != null ? m.getCoefficient() : 1);

        // Curriculum entries — list of { curriculum_id, specialty_id, specialty_name,
        // year_id, year_label, semester, study_year } so the admin UI can render badges.
        List<Curriculum> curriculumRows = curriculumRepo.findByModuleModuleId(m.getModuleId());
        List<Map<String, Object>> curriculum = curriculumRows.stream()
                .map(c -> {
                    Map<String, Object> cm = new LinkedHashMap<>();
                    cm.put("curriculum_id", c.getCurriculumId());
                    cm.put("specialty_id",
                            c.getSpecialty() != null ? c.getSpecialty().getSpecialtyId() : null);
                    cm.put("specialty_name",
                            c.getSpecialty() != null ? c.getSpecialty().getName() : null);
                    cm.put("year_id",
                            c.getAcademicYear() != null ? c.getAcademicYear().getYearId() : null);
                    cm.put("year_label",
                            c.getAcademicYear() != null ? c.getAcademicYear().getLabel() : null);
                    cm.put("semester",    c.getSemester());
                    cm.put("study_year", c.getStudyYear());
                    return cm;
                })
                .collect(Collectors.toList());
        map.put("curriculum", curriculum);

        // Representative top-level semester. course-detail.html and
        // courses-list.html both read `course.semester` for the header
        // badge / filter — without this admins see "S?".
        Integer fallbackSemester = curriculumRows.stream()
                .map(Curriculum::getSemester)
                .filter(Objects::nonNull)
                .findFirst()
                .orElse(1);
        map.put("semester", fallbackSemester);

        return map;
    }

    /**
     * Student-facing view of a module — same as mapBasic but ALSO embeds a
     * top-level `semester` resolved from the student's specialty curriculum
     * entry. courses-list.html and course-detail.html read `m.semester` to
     * render "S1" / "S2" badges and the semester filter; without this they
     * see "S?" everywhere.
     *
     * Resolution order: curriculum row matching the student's specialty →
     * any curriculum row for the module → 1 (fallback).
     */
    private Map<String, Object> mapForStudent(Module m, Integer studentSpecialtyId) {
        Map<String, Object> map = mapBasic(m);

        List<Curriculum> rows = curriculumRepo.findByModuleModuleId(m.getModuleId());
        Integer semester = null;

        if (studentSpecialtyId != null) {
            for (Curriculum c : rows) {
                if (c.getSpecialty() != null
                        && Objects.equals(c.getSpecialty().getSpecialtyId(), studentSpecialtyId)) {
                    semester = c.getSemester();
                    break;
                }
            }
        }
        if (semester == null && !rows.isEmpty()) {
            // Fallback — any row with a non-null semester.
            for (Curriculum c : rows) {
                if (c.getSemester() != null) { semester = c.getSemester(); break; }
            }
        }
        map.put("semester", semester != null ? semester : 1);
        return map;
    }

    /**
     * Walk student profile → section → specialty. Returns null if the
     * student is not yet placed in a section (which means the courses list
     * will fall back to "any" semester rather than getting it from the
     * specialty's curriculum).
     */
    private Integer resolveStudentSpecialtyId(User user) {
        if (user == null) return null;
        StudentProfile sp = studentProfileRepo.findByUserUserId(user.getUserId()).orElse(null);
        if (sp == null) return null;
        Section section = sp.getSection();
        if (section == null || section.getSpecialty() == null) return null;
        return section.getSpecialty().getSpecialtyId();
    }

    private User resolve(UserDetails p) {
        return userRepo.findByUsername(p.getUsername())
                .orElseThrow(() -> new RuntimeException("User not found"));
    }
}