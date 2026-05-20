package com.university.backend.controller;

import com.university.backend.entity.ActivitySession;
import com.university.backend.entity.Attendance;
import com.university.backend.entity.User;
import com.university.backend.repository.UserRepository;
import com.university.backend.service.AttendanceService;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.core.userdetails.UserDetails;
import org.springframework.web.bind.annotation.*;

import java.time.LocalDate;
import java.util.List;
import java.util.Map;

@RestController
@RequestMapping("/api/sessions")
public class AttendanceController {

    private final AttendanceService attendanceService;
    private final UserRepository    userRepository;

    public AttendanceController(AttendanceService attendanceService, UserRepository userRepository) {
        this.attendanceService = attendanceService;
        this.userRepository = userRepository;
    }


    /** POST /api/sessions/{sessionId}/qr — Teacher: generate QR token */
    @PostMapping("/{sessionId}/qr")
    @PreAuthorize("hasAnyAuthority('TEACHER', 'ADMIN')")
    public ResponseEntity<ActivitySession> generateQr(@PathVariable Integer sessionId,
                                                      @AuthenticationPrincipal UserDetails principal) {
        // Teachers can only generate QRs for their own sessions; admins pass.
        // assertCanEditAttendance accepts either an existing ActivitySession id
        // OR a timetable slot id (generateQrToken handles both shapes), so we
        // only check ownership when the session row already exists. If it
        // doesn't, generateQrToken will create it from a timetable slot and
        // the slot itself carries the teacher binding.
        Integer callerId = resolveId(principal);
        attendanceService.assertCanEditSessionOrSlot(sessionId, callerId);
        return ResponseEntity.ok(attendanceService.generateQrToken(sessionId));
    }

    /** POST /api/sessions/attend?qrToken={token} — Student: scan QR */
    @PostMapping("/attend")
    @PreAuthorize("hasAuthority('STUDENT')")
    public ResponseEntity<Attendance> markAttendance(
            @RequestParam String qrToken,
            Authentication authentication) {
        User student = userRepository.findByUsername(authentication.getName())
                .orElseThrow(() -> new RuntimeException("User not found"));
        return ResponseEntity.ok(
                attendanceService.markAttendanceByQr(qrToken, student.getUserId()));
    }

    /** GET /api/sessions/{sessionId}/attendance — Teacher/Admin: roster view */
    @GetMapping("/{sessionId}/attendance")
    @PreAuthorize("hasAnyAuthority('TEACHER', 'ADMIN')")
    public ResponseEntity<List<Attendance>> getSessionAttendance(@PathVariable Integer sessionId,
                                                                 @AuthenticationPrincipal UserDetails principal) {
        attendanceService.assertCanEditAttendance(sessionId, resolveId(principal));
        return ResponseEntity.ok(attendanceService.getSessionAttendance(sessionId));
    }

    /** POST /api/sessions/{sessionId}/attendance — Teacher: bulk mark */
    @PostMapping("/{sessionId}/attendance")
    @PreAuthorize("hasAnyAuthority('TEACHER', 'ADMIN')")
    public ResponseEntity<?> markBulkAttendance(
            @PathVariable Integer sessionId,
            @RequestBody Map<String, Object> body,
            @AuthenticationPrincipal UserDetails principal) {

        @SuppressWarnings("unchecked")
        List<Integer> studentIds = (List<Integer>) body.get("student_ids");
        @SuppressWarnings("unchecked")
        List<Integer> presentIds = (List<Integer>) body.get("present_ids");

        if (studentIds == null) {
            return ResponseEntity.badRequest().body(Map.of("error", "student_ids required"));
        }

        Integer markedBy = resolveId(principal);
        attendanceService.assertCanEditAttendance(sessionId, markedBy);
        int marked = attendanceService.markBulkAttendance(sessionId, studentIds,
                presentIds != null ? presentIds : List.of(), markedBy);
        return ResponseEntity.ok(Map.of("ok", true, "marked", marked));
    }

    /** GET /api/sessions/{sessionId}/not-present — Teacher: students who haven't scanned */
    @GetMapping("/{sessionId}/not-present")
    @PreAuthorize("hasAnyAuthority('TEACHER', 'ADMIN')")
    public ResponseEntity<?> getNotPresentStudents(@PathVariable Integer sessionId,
                                                   @AuthenticationPrincipal UserDetails principal) {
        attendanceService.assertCanEditAttendance(sessionId, resolveId(principal));
        return ResponseEntity.ok(attendanceService.getNotPresentStudents(sessionId));
    }

    /**
     * POST /api/sessions/{sessionId}/recover — Teacher (of this session) or admin.
     * Body: { "student_id": 42 }
     *
     * Forces a (session, student) attendance row to PRESENT regardless of
     * prior status. Use for late arrivals and recovered sessions.
     */
    @PostMapping("/{sessionId}/recover")
    @PreAuthorize("hasAnyAuthority('TEACHER', 'ADMIN')")
    public ResponseEntity<?> recoverPresence(
            @PathVariable Integer sessionId,
            @RequestBody Map<String, Object> body,
            @AuthenticationPrincipal UserDetails principal) {

        Object raw = body == null ? null : body.get("student_id");
        if (raw == null) return ResponseEntity.badRequest().body(Map.of("error", "student_id required"));
        Integer studentId;
        try { studentId = Integer.valueOf(String.valueOf(raw)); }
        catch (NumberFormatException e) {
            return ResponseEntity.badRequest().body(Map.of("error", "student_id must be a number"));
        }

        Integer callerId = resolveId(principal);
        try {
            attendanceService.assertCanEditAttendance(sessionId, callerId);
            Attendance a = attendanceService.recoverPresence(sessionId, studentId, callerId);
            return ResponseEntity.ok(Map.of(
                    "ok",            true,
                    "attendance_id", a.getAttendanceId(),
                    "status",        a.getStatus()));
        } catch (org.springframework.security.access.AccessDeniedException e) {
            return ResponseEntity.status(403).body(Map.of("error", e.getMessage()));
        } catch (RuntimeException e) {
            return ResponseEntity.badRequest().body(Map.of("error", e.getMessage()));
        }
    }

    /** GET /api/sessions/my-attendance — Student: per-module summary */
    @GetMapping("/my-attendance")
    @PreAuthorize("hasAuthority('STUDENT')")
    public ResponseEntity<?> getMyAttendance(Authentication authentication) {
        User student = userRepository.findByUsername(authentication.getName())
                .orElseThrow(() -> new RuntimeException("User not found"));
        return ResponseEntity.ok(attendanceService.getStudentSummary(student.getUserId()));
    }

    /** GET /api/sessions/admin/log — Admin attendance dashboard. */
    @GetMapping("/admin/log")
    @PreAuthorize("hasAuthority('ADMIN')")
    public ResponseEntity<?> getAdminLog(
            @RequestParam(value = "from", required = false)
                @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate from,
            @RequestParam(value = "to", required = false)
                @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate to,
            @RequestParam(value = "status",     required = false) String status,
            @RequestParam(value = "module_id",  required = false) Integer moduleId,
            @RequestParam(value = "group_id",   required = false) Integer groupId) {
        return ResponseEntity.ok(attendanceService.getAdminLog(from, to, status, moduleId, groupId));
    }

    private Integer resolveId(UserDetails p) {
        return userRepository.findByUsername(p.getUsername())
            .map(User::getUserId)
            .orElseThrow(() -> new RuntimeException("User not found"));
    }
}
