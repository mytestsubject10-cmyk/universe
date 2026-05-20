package com.university.backend.service;

import com.university.backend.entity.Attendance;
import com.university.backend.entity.User;
import com.university.backend.enums.UserRole;
import com.university.backend.repository.AttendanceRepository;
import com.university.backend.repository.UserRepository;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.multipart.MultipartFile;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.time.LocalDateTime;
import java.util.*;
import java.util.stream.Collectors;

/**
 * Absence justification workflow.
 *
 *  - Student submits a doctor's note / official document for an ABSENT row.
 *      → status becomes "PENDING_REVIEW", file is stored, reason is recorded.
 *  - Admin reviews pending justifications and either approves or rejects.
 *      → APPROVE: status → "EXCUSED", justified=true
 *      → REJECT : status → "ABSENT",  justified=false (reason text retained for audit)
 */
@Service
public class JustificationService {

    private final AttendanceRepository attendanceRepo;
    private final UserRepository userRepo;

    public JustificationService(AttendanceRepository attendanceRepo, UserRepository userRepo) {
        this.attendanceRepo = attendanceRepo;
        this.userRepo = userRepo;
    }


    private static final long MAX_FILE_BYTES = 10L * 1024 * 1024;   // 10 MB
    private static final Set<String> ALLOWED_EXTS = Set.of(
            "pdf", "png", "jpg", "jpeg", "webp", "doc", "docx");

    // ─────────────────────────────────────────────────────────────
    //  STUDENT  ─ submit a justification
    // ─────────────────────────────────────────────────────────────
    @Transactional
    public Map<String, Object> submit(Integer attendanceId, Integer studentId,
                                       String reason, MultipartFile file) {
        if (reason == null || reason.isBlank()) {
            throw new IllegalArgumentException("A reason is required.");
        }
        if (file == null || file.isEmpty()) {
            throw new IllegalArgumentException("A supporting document is required.");
        }

        Attendance att = attendanceRepo.findById(attendanceId)
                .orElseThrow(() -> new RuntimeException("Attendance record not found."));

        // Only the owning student may submit; only ABSENT rows can be justified.
        if (att.getStudent() == null || !att.getStudent().getUserId().equals(studentId)) {
            throw new AccessDeniedException("You can only justify your own absences.");
        }
        String currentStatus = att.getStatus();
        if (!"ABSENT".equals(currentStatus) && !"PENDING_REVIEW".equals(currentStatus)) {
            throw new IllegalStateException(
                    "Only absent sessions can be justified (current status: " + currentStatus + ").");
        }

        String storedPath = saveDocument(file);

        att.setJustificationDetails(reason.trim());
        att.setDocumentPath(storedPath);
        att.setStatus("PENDING_REVIEW");
        att.setJustified(false);
        // markedAt is intentionally NOT touched — we keep the original absence timestamp.

        attendanceRepo.save(att);
        return toDto(att);
    }

    // ─────────────────────────────────────────────────────────────
    //  ADMIN ─ list everything awaiting review
    // ─────────────────────────────────────────────────────────────
    @Transactional(readOnly = true)
    public List<Map<String, Object>> listPending() {
        return attendanceRepo.findAll().stream()
                .filter(a -> "PENDING_REVIEW".equals(a.getStatus()))
                .sorted(Comparator.comparing(
                        (Attendance a) -> a.getMarkedAt() == null
                                ? LocalDateTime.MIN
                                : a.getMarkedAt())
                        .reversed())
                .map(this::toDto)
                .collect(Collectors.toList());
    }

    // ─────────────────────────────────────────────────────────────
    //  ADMIN ─ approve / reject
    // ─────────────────────────────────────────────────────────────
    @Transactional
    public Map<String, Object> review(Integer attendanceId, Integer adminId,
                                       boolean approve, String adminNote) {
        User admin = userRepo.findById(adminId)
                .orElseThrow(() -> new RuntimeException("User not found."));
        if (admin.getRole() != UserRole.ADMIN) {
            throw new AccessDeniedException("Only administrators can review justifications.");
        }

        Attendance att = attendanceRepo.findById(attendanceId)
                .orElseThrow(() -> new RuntimeException("Attendance record not found."));
        if (!"PENDING_REVIEW".equals(att.getStatus())) {
            throw new IllegalStateException("This justification is not pending review.");
        }

        if (approve) {
            att.setStatus("EXCUSED");
            att.setJustified(true);
        } else {
            att.setStatus("ABSENT");
            att.setJustified(false);
        }

        // Append admin note (if any) to the justification details, audit-style.
        if (adminNote != null && !adminNote.isBlank()) {
            String prior = att.getJustificationDetails() == null ? "" : att.getJustificationDetails();
            att.setJustificationDetails(
                    prior + "\n\n[Admin " + admin.getFullName() + " — "
                          + (approve ? "APPROVED" : "REJECTED") + "]: " + adminNote.trim());
        }

        att.setMarkedBy(adminId);   // re-stamp who last touched it
        attendanceRepo.save(att);
        return toDto(att);
    }

    // ─────────────────────────────────────────────────────────────
    //  Helpers
    // ─────────────────────────────────────────────────────────────
    private String saveDocument(MultipartFile file) {
        if (file.getSize() > MAX_FILE_BYTES) {
            throw new IllegalArgumentException("File too large (max 10 MB).");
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
        if (!ALLOWED_EXTS.contains(ext)) {
            throw new IllegalArgumentException("File extension not allowed: ." + ext);
        }
        try {
            String safe = original.replaceAll("[^a-zA-Z0-9._-]", "_");
            if (safe.contains("..") || safe.startsWith("/") || safe.startsWith("\\")) {
                throw new IllegalArgumentException("Invalid filename.");
            }
            String filename = System.currentTimeMillis() + "_" + safe;
            Path dir = Paths.get("uploads", "justifications");
            Files.createDirectories(dir);
            Files.copy(file.getInputStream(), dir.resolve(filename));
            return "/uploads/justifications/" + filename;
        } catch (IOException e) {
            throw new RuntimeException("Failed to store file: " + e.getMessage(), e);
        }
    }

    private Map<String, Object> toDto(Attendance a) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("attendance_id", a.getAttendanceId());
        m.put("status", a.getStatus());
        m.put("justified", a.isJustified());
        m.put("justification_details", a.getJustificationDetails());
        m.put("document_path", a.getDocumentPath());
        m.put("marked_at", a.getMarkedAt());

        if (a.getStudent() != null) {
            Map<String, Object> s = new LinkedHashMap<>();
            s.put("user_id",   a.getStudent().getUserId());
            s.put("full_name", a.getStudent().getFullName());
            s.put("email",     a.getStudent().getEmail());
            m.put("student", s);
        }

        if (a.getSession() != null) {
            Map<String, Object> sess = new LinkedHashMap<>();
            sess.put("session_id", a.getSession().getSessionId());
            sess.put("start_time", a.getSession().getStartTime());
            sess.put("end_time",   a.getSession().getEndTime());
            sess.put("session_type", a.getSession().getSessionType());
            if (a.getSession().getModule() != null) {
                sess.put("module_id",   a.getSession().getModule().getModuleId());
                sess.put("module_name", a.getSession().getModule().getName());
            }
            m.put("session", sess);
        }

        return m;
    }
}
