package com.university.backend.service;

import com.university.backend.entity.OfficeHour;
import com.university.backend.entity.User;
import com.university.backend.enums.UserRole;
import com.university.backend.repository.OfficeHourRepository;
import com.university.backend.repository.UserRepository;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDateTime;
import java.time.LocalTime;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Office-hour management. Teachers maintain their own slots; everybody else
 * gets a read-only view of any teacher's hours. Used by the timetable page
 * to surface "when can I drop in to see this lecturer?".
 */
@Service
public class OfficeHourService {

    private final OfficeHourRepository officeHourRepo;
    private final UserRepository       userRepo;

    public OfficeHourService(OfficeHourRepository officeHourRepo, UserRepository userRepo) {
        this.officeHourRepo = officeHourRepo;
        this.userRepo = userRepo;
    }


    /** Days we accept — matches the timetable's day vocabulary so the
     *  front-end can render both on the same week grid. */
    private static final Set<String> VALID_DAYS = Set.of(
            "Monday", "Tuesday", "Wednesday", "Thursday", "Friday", "Saturday", "Sunday");

    // ─────────────────────────────────────────────────────────────
    //  READ
    // ─────────────────────────────────────────────────────────────

    @Transactional(readOnly = true)
    public List<Map<String, Object>> listForTeacher(Integer teacherId) {
        // Verify the user exists and is actually a teacher; otherwise calling
        // /office-hours/teacher/123 for a student ID would silently return [].
        User u = userRepo.findById(teacherId)
                .orElseThrow(() -> new IllegalArgumentException("Teacher not found."));
        if (u.getRole() != UserRole.TEACHER) {
            throw new IllegalArgumentException("User is not a teacher.");
        }
        return officeHourRepo
                .findByTeacherUserIdOrderByDayOfWeekAscStartTimeAsc(teacherId)
                .stream()
                .map(this::toDto)
                .toList();
    }

    // ─────────────────────────────────────────────────────────────
    //  WRITE — teacher acts on their own slots only
    // ─────────────────────────────────────────────────────────────

    @Transactional
    public Map<String, Object> create(Integer teacherUserId, Map<String, Object> body) {
        User teacher = requireTeacher(teacherUserId);

        OfficeHour oh = new OfficeHour();
        oh.setTeacher(teacher);
        applyFromBody(oh, body, /* requireAll = */ true);
        oh.setCreatedAt(LocalDateTime.now());
        oh.setUpdatedAt(LocalDateTime.now());

        OfficeHour saved = officeHourRepo.save(oh);
        return toDto(saved);
    }

    @Transactional
    public Map<String, Object> update(Integer teacherUserId, Integer id, Map<String, Object> body) {
        OfficeHour oh = officeHourRepo.findById(id)
                .orElseThrow(() -> new IllegalArgumentException("Office hour not found."));

        // A teacher can only edit their OWN entries. We check by user id
        // rather than re-resolving the User object — cheaper and the DB
        // FK guarantees the teacher row exists.
        if (oh.getTeacher() == null
                || !oh.getTeacher().getUserId().equals(teacherUserId)) {
            throw new IllegalArgumentException("You can only edit your own office hours.");
        }

        applyFromBody(oh, body, /* requireAll = */ false);
        oh.setUpdatedAt(LocalDateTime.now());

        return toDto(officeHourRepo.save(oh));
    }

    @Transactional
    public void delete(Integer teacherUserId, Integer id) {
        OfficeHour oh = officeHourRepo.findById(id)
                .orElseThrow(() -> new IllegalArgumentException("Office hour not found."));
        if (oh.getTeacher() == null
                || !oh.getTeacher().getUserId().equals(teacherUserId)) {
            throw new IllegalArgumentException("You can only delete your own office hours.");
        }
        officeHourRepo.delete(oh);
    }

    // ─────────────────────────────────────────────────────────────
    //  Helpers
    // ─────────────────────────────────────────────────────────────

    /** Resolves a user and refuses anything that isn't a TEACHER. Used at
     *  the create() path so we never end up with an OfficeHour pointing at
     *  an admin or student row. */
    private User requireTeacher(Integer userId) {
        User u = userRepo.findById(userId)
                .orElseThrow(() -> new IllegalArgumentException("User not found."));
        if (u.getRole() != UserRole.TEACHER) {
            throw new IllegalArgumentException("Only teachers can have office hours.");
        }
        return u;
    }

    /**
     * Pulls fields out of the request body and applies them to `oh`, with
     * the same parsing/validation regardless of create vs update.
     *
     * On create we require day/start/end (the DB columns for start/end are
     * NOT NULL); on update missing fields are simply ignored, which lets
     * the front-end PATCH-style edit a single field if it wants.
     */
    private void applyFromBody(OfficeHour oh, Map<String, Object> body, boolean requireAll) {
        String day        = strOrNull(body.get("day_of_week"));
        String startStr   = strOrNull(body.get("start_time"));
        String endStr     = strOrNull(body.get("end_time"));
        String location   = strOrNull(body.get("location"));

        if (requireAll) {
            if (day == null)      throw new IllegalArgumentException("Day of week is required.");
            if (startStr == null) throw new IllegalArgumentException("Start time is required.");
            if (endStr == null)   throw new IllegalArgumentException("End time is required.");
        }

        if (day != null) {
            if (!VALID_DAYS.contains(day)) {
                throw new IllegalArgumentException(
                        "day_of_week must be one of: Monday, Tuesday, Wednesday, "
                      + "Thursday, Friday, Saturday, Sunday");
            }
            oh.setDayOfWeek(day);
        }

        LocalTime start = oh.getStartTime();
        LocalTime end   = oh.getEndTime();

        if (startStr != null) {
            start = parseTime(startStr, "start_time");
            oh.setStartTime(start);
        }
        if (endStr != null) {
            end = parseTime(endStr, "end_time");
            oh.setEndTime(end);
        }

        // Cross-field rule: end must be strictly after start. We check
        // whichever combination of (existing, new) values is present after
        // the assignments above.
        if (start != null && end != null && !end.isAfter(start)) {
            throw new IllegalArgumentException("End time must be after start time.");
        }

        if (body.containsKey("location")) {
            // explicit null/blank from client clears the field
            if (location != null && location.length() > 50) {
                throw new IllegalArgumentException("Location must be 50 characters or fewer.");
            }
            oh.setLocation(location);
        }
    }

    private static String strOrNull(Object v) {
        if (v == null) return null;
        String s = v.toString().trim();
        return s.isEmpty() ? null : s;
    }

    private static LocalTime parseTime(String raw, String fieldName) {
        try {
            return LocalTime.parse(raw);
        } catch (Exception e) {
            throw new IllegalArgumentException(fieldName + " must be in HH:mm format.");
        }
    }

    private Map<String, Object> toDto(OfficeHour oh) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("office_hour_id", oh.getOfficeHourId());
        m.put("teacher_id",     oh.getTeacher() != null ? oh.getTeacher().getUserId()   : null);
        m.put("teacher_name",   oh.getTeacher() != null ? oh.getTeacher().getFullName() : null);
        m.put("day_of_week",    oh.getDayOfWeek());
        m.put("start_time",     oh.getStartTime() != null ? oh.getStartTime().toString() : null);
        m.put("end_time",       oh.getEndTime()   != null ? oh.getEndTime().toString()   : null);
        m.put("location",       oh.getLocation());
        return m;
    }
}
