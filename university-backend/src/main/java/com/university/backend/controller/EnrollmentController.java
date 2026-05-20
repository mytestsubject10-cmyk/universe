package com.university.backend.controller;

import com.university.backend.entity.AcademicYear;
import com.university.backend.entity.Enrollment;
import com.university.backend.entity.Module;
import com.university.backend.entity.User;
import com.university.backend.repository.*;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.core.userdetails.UserDetails;
import org.springframework.web.bind.annotation.*;

import java.time.LocalDateTime;
import java.util.Map;

@RestController
@RequestMapping("/api/enrollments")
@PreAuthorize("hasAuthority('STUDENT')")
public class EnrollmentController {

    private final EnrollmentRepository   enrollmentRepo;
    private final UserRepository         userRepo;
    private final ModuleRepository       moduleRepo;
    private final AcademicYearRepository academicYearRepo;

    public EnrollmentController(EnrollmentRepository enrollmentRepo, UserRepository userRepo, ModuleRepository moduleRepo, AcademicYearRepository academicYearRepo) {
        this.enrollmentRepo = enrollmentRepo;
        this.userRepo = userRepo;
        this.moduleRepo = moduleRepo;
        this.academicYearRepo = academicYearRepo;
    }


    // ── POST /api/enrollments ───────────────────────────────────
    @PostMapping
    public ResponseEntity<?> enroll(
            @RequestBody Map<String, Object> body,
            @AuthenticationPrincipal UserDetails principal) {

        Integer moduleId = (Integer) body.get("module_id");
        if (moduleId == null) {
            return ResponseEntity.badRequest().body(Map.of("error", "module_id is required"));
        }

        User student = resolve(principal);
        Module module = moduleRepo.findById(moduleId)
                .orElseThrow(() -> new RuntimeException("Module not found"));

        if (enrollmentRepo.existsByStudentUserIdAndModuleModuleId(student.getUserId(), moduleId)) {
            return ResponseEntity.badRequest().body(Map.of("error", "Already enrolled in this module"));
        }

        AcademicYear year = academicYearRepo.findAll().stream()
                .reduce((a, b) -> a.getYearId() > b.getYearId() ? a : b)
                .orElseThrow(() -> new RuntimeException("No academic year found"));

        Enrollment enrollment = new Enrollment();
        enrollment.setStudent(student);
        enrollment.setModule(module);
        enrollment.setAcademicYear(year);
        enrollment.setEnrolledAt(LocalDateTime.now());
        enrollmentRepo.save(enrollment);

        return ResponseEntity.status(201).body(Map.of(
            "enrollment_id", enrollment.getEnrollmentId(),
            "module_id",     moduleId,
            "module_name",   module.getName()
        ));
    }

    // ── DELETE /api/enrollments/{moduleId} ──────────────────────
    @DeleteMapping("/{moduleId}")
    public ResponseEntity<?> drop(
            @PathVariable Integer moduleId,
            @AuthenticationPrincipal UserDetails principal) {

        User student = resolve(principal);

        Enrollment enrollment = enrollmentRepo
                .findByStudentUserIdAndModuleModuleId(student.getUserId(), moduleId)
                .orElseThrow(() -> new RuntimeException("Enrollment not found"));

        enrollmentRepo.delete(enrollment);
        return ResponseEntity.ok(Map.of("ok", true));
    }

    private User resolve(UserDetails p) {
        return userRepo.findByUsername(p.getUsername())
                .orElseThrow(() -> new RuntimeException("User not found"));
    }
}