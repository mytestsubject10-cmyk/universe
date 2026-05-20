package com.university.backend.controller;

import com.university.backend.dto.response.TimetableSlotResponse;
import com.university.backend.entity.User;
import com.university.backend.enums.UserRole;
import com.university.backend.repository.UserRepository;
import com.university.backend.service.TimetableService;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.core.userdetails.UserDetails;
import org.springframework.web.bind.annotation.*;

import java.util.List;
import java.util.Map;

@RestController
@RequestMapping("/api/timetable")
public class TimetableController {

    private final TimetableService timetableService;
    private final UserRepository   userRepository;

    public TimetableController(TimetableService timetableService, UserRepository userRepository) {
        this.timetableService = timetableService;
        this.userRepository = userRepository;
    }


    /** Student → own timetable. Teacher → teaching slots. Admin → all slots. */
    @GetMapping
    public ResponseEntity<?> get(@AuthenticationPrincipal UserDetails principal) {
        User user = userRepository.findByUsername(principal.getUsername())
                .orElseThrow(() -> new RuntimeException("User not found"));
        if (user.getRole() == UserRole.STUDENT)
            return ResponseEntity.ok(timetableService.getForStudent(user.getUserId()));
        if (user.getRole() == UserRole.TEACHER)
            return ResponseEntity.ok(timetableService.getForTeacher(user.getUserId()));
        return ResponseEntity.ok(timetableService.getAll());
    }

    @GetMapping("/teacher")
    public ResponseEntity<?> getTeacher(@AuthenticationPrincipal UserDetails principal) {
        User user = userRepository.findByUsername(principal.getUsername())
                .orElseThrow(() -> new RuntimeException("User not found"));
        return ResponseEntity.ok(timetableService.getForTeacher(user.getUserId()));
    }

    /**
     * POST /api/timetable — admin creates a new timetable slot.
     * Body: { module_id, teacher_id, room_id, section_id,
     *         day_of_week, start_time (HH:mm), end_time (HH:mm) }
     */
    @PostMapping
    @PreAuthorize("hasAuthority('ADMIN')")
    public ResponseEntity<TimetableSlotResponse> create(@RequestBody Map<String, Object> body) {
        return ResponseEntity.status(201).body(timetableService.create(body));
    }

    /**
     * POST /api/timetable/check-conflict — admin asks "would this slot
     * collide with anything I've already scheduled?"
     *
     * Same body shape as create(). Optionally include `slot_id` to exclude
     * a specific slot from the check (useful for future edit flows so a
     * row doesn't conflict with itself).
     *
     * Returns: { conflicts: [...] } — empty when the slot is safe to save.
     * Each element describes one conflict (room / teacher / section).
     */
    @PostMapping("/check-conflict")
    @PreAuthorize("hasAuthority('ADMIN')")
    public ResponseEntity<?> checkConflict(@RequestBody Map<String, Object> body) {
        List<Map<String, Object>> conflicts = timetableService.checkConflicts(body);
        return ResponseEntity.ok(Map.of(
                "conflicts", conflicts,
                "ok",        conflicts.isEmpty()
        ));
    }

    /**
     * DELETE /api/timetable/{slotId} — admin deletes a timetable slot.
     */
    @DeleteMapping("/{slotId}")
    @PreAuthorize("hasAuthority('ADMIN')")
    public ResponseEntity<?> delete(@PathVariable Integer slotId) {
        timetableService.delete(slotId);
        return ResponseEntity.ok(Map.of("ok", true));
    }
}
