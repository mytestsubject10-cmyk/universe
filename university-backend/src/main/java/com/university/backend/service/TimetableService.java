package com.university.backend.service;

import com.university.backend.dto.response.TimetableSlotResponse;
import com.university.backend.entity.*;
import com.university.backend.enums.SessionType;
import com.university.backend.repository.*;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalTime;
import java.util.*;
import java.util.stream.Collectors;

@Service
public class TimetableService {

    private final TimetableRepository      timetableRepository;
    private final StudentProfileRepository studentProfileRepository;
    private final ModuleRepository         moduleRepository;
    private final UserRepository           userRepository;
    private final RoomRepository           roomRepository;
    private final SectionRepository        sectionRepository;
    private final StudentGroupRepository   studentGroupRepository;

    public TimetableService(TimetableRepository timetableRepository, StudentProfileRepository studentProfileRepository, ModuleRepository moduleRepository, UserRepository userRepository, RoomRepository roomRepository, SectionRepository sectionRepository, StudentGroupRepository studentGroupRepository) {
        this.timetableRepository = timetableRepository;
        this.studentProfileRepository = studentProfileRepository;
        this.moduleRepository = moduleRepository;
        this.userRepository = userRepository;
        this.roomRepository = roomRepository;
        this.sectionRepository = sectionRepository;
        this.studentGroupRepository = studentGroupRepository;
    }


    public List<TimetableSlotResponse> getForStudent(Integer userId) {
        StudentProfile sp = studentProfileRepository.findByUserUserId(userId).orElse(null);
        if (sp == null) return List.of();

        // Collect slots from both dimensions: section-wide slots (typically LECTURE)
        // and group-specific slots (typically TUTORIAL / PRACTICAL). A student belongs
        // to one section and one group; both sets are needed for a complete timetable.
        List<Timetable> slots = new ArrayList<>();
        if (sp.getSection() != null)
            slots.addAll(timetableRepository.findBySectionSectionId(sp.getSection().getSectionId()));
        if (sp.getGroup() != null)
            slots.addAll(timetableRepository.findByGroupGroupId(sp.getGroup().getGroupId()));

        // De-duplicate by slot_id in case a slot is somehow linked to both.
        return slots.stream()
                .collect(Collectors.toMap(Timetable::getSlotId, t -> t, (a, b) -> a))
                .values().stream()
                .map(this::map)
                .collect(Collectors.toList());
    }

    public List<TimetableSlotResponse> getForTeacher(Integer userId) {
        return timetableRepository.findByTeacherUserId(userId)
                .stream().map(this::map).collect(Collectors.toList());
    }

    public List<TimetableSlotResponse> getAll() {
        return timetableRepository.findAll().stream().map(this::map).collect(Collectors.toList());
    }

    /**
     * POST /api/timetable — create a new timetable slot.
     * Expected body keys: module_id, teacher_id, room_id, section_id,
     *                     day_of_week, start_time, end_time, session_type
     *
     * Runs the same conflict check as /check-conflict before saving so we
     * give a clean error for teacher / section conflicts (the DB only
     * enforces room conflicts via fn_check_room_conflict).
     */
    @Transactional
    public TimetableSlotResponse create(Map<String, Object> body) {
        // Proactive check: refuse the request before INSERT if we can detect
        // a clash. This keeps the error message uniform and gives the same
        // shape the frontend's pre-submit check uses.
        List<Map<String, Object>> conflicts = checkConflicts(body);
        if (!conflicts.isEmpty()) {
            // Single-line summary for the toast / error string.
            String summary = conflicts.stream()
                    .map(c -> String.valueOf(c.get("message")))
                    .collect(Collectors.joining("; "));
            throw new IllegalArgumentException("Conflict — " + summary);
        }

        Timetable slot = new Timetable();

        if (body.get("module_id") != null)
            slot.setModule(moduleRepository.getReferenceById(toInt(body.get("module_id"))));
        if (body.get("teacher_id") != null)
            slot.setTeacher(userRepository.getReferenceById(toInt(body.get("teacher_id"))));
        if (body.get("room_id") != null)
            slot.setRoom(roomRepository.getReferenceById(toInt(body.get("room_id"))));
        if (body.get("section_id") != null)
            slot.setSection(sectionRepository.getReferenceById(toInt(body.get("section_id"))));
        if (body.get("group_id") != null)
            slot.setGroup(studentGroupRepository.getReferenceById(toInt(body.get("group_id"))));

        if (body.get("day_of_week") != null)
            slot.setDayOfWeek((String) body.get("day_of_week"));
        if (body.get("start_time") != null)
            slot.setStartTime(LocalTime.parse((String) body.get("start_time")));
        if (body.get("end_time") != null)
            slot.setEndTime(LocalTime.parse((String) body.get("end_time")));
        // session_type is NOT NULL in the schema — always persist it.
        if (body.get("session_type") != null)
            slot.setSessionType(SessionType.valueOf(((String) body.get("session_type")).toUpperCase()));

        Timetable saved = timetableRepository.save(slot);
        return map(timetableRepository.findById(saved.getSlotId()).orElse(saved));
    }

    /**
     * Pre-submit conflict detection. Returns one descriptor per conflict
     * found, across three dimensions:
     *
     *   - ROOM    → same room booked in another slot on the same day
     *               that overlaps. (DB also enforces this via trigger.)
     *   - TEACHER → same teacher already teaching another slot in the same
     *               window on the same day.
     *   - SECTION → same section already has another class booked in the
     *               same window. Catches "two lectures stacked on the same
     *               group of students".
     *
     * Return shape (per element):
     *   {
     *     dimension: "ROOM" | "TEACHER" | "SECTION",
     *     message:   "Room A1 is booked for Algorithms (08:00–09:30) on Monday",
     *     existing_slot_id, day, start, end,
     *     module_name, teacher_name, room_name, section_name
     *   }
     *
     * Empty list = no conflicts → safe to save.
     */
    @Transactional(readOnly = true)
    public List<Map<String, Object>> checkConflicts(Map<String, Object> body) {
        // Required fields. Without them there's nothing to check, so we
        // treat that as "no conflict" — the create() validation path will
        // separately surface the missing-field error.
        String day = (String) body.get("day_of_week");
        LocalTime start = parseTimeOrNull(body.get("start_time"));
        LocalTime end   = parseTimeOrNull(body.get("end_time"));
        if (day == null || start == null || end == null) return List.of();
        if (!start.isBefore(end)) {
            // Reversed/zero range — not a conflict, but worth telling the
            // admin before they hit save.
            Map<String, Object> bad = new LinkedHashMap<>();
            bad.put("dimension", "TIME_RANGE");
            bad.put("message", "Start time must be before end time.");
            return List.of(bad);
        }

        Integer excludeSlotId = body.get("slot_id") != null ? toInt(body.get("slot_id")) : -1;

        List<Map<String, Object>> out = new ArrayList<>();

        Integer roomId = body.get("room_id") != null ? toInt(body.get("room_id")) : null;
        if (roomId != null) {
            for (Timetable t : timetableRepository.findRoomConflicts(roomId, day, start, end, excludeSlotId)) {
                out.add(describe("ROOM", t,
                        "Room " + roomName(t)
                                + " is already booked "
                                + windowStr(t)
                                + " on " + day
                                + (t.getModule() != null ? " (" + t.getModule().getName() + ")" : "")));
            }
        }

        Integer teacherId = body.get("teacher_id") != null ? toInt(body.get("teacher_id")) : null;
        if (teacherId != null) {
            for (Timetable t : timetableRepository.findTeacherConflicts(teacherId, day, start, end, excludeSlotId)) {
                out.add(describe("TEACHER", t,
                        teacherName(t) + " is already teaching "
                                + windowStr(t)
                                + " on " + day
                                + (t.getModule() != null ? " (" + t.getModule().getName() + ")" : "")));
            }
        }

        Integer sectionId = body.get("section_id") != null ? toInt(body.get("section_id")) : null;
        if (sectionId != null) {
            for (Timetable t : timetableRepository.findSectionConflicts(sectionId, day, start, end, excludeSlotId)) {
                out.add(describe("SECTION", t,
                        "Section " + sectionName(t)
                                + " already has a class "
                                + windowStr(t)
                                + " on " + day
                                + (t.getModule() != null ? " (" + t.getModule().getName() + ")" : "")));
            }
        }

        return out;
    }

    /**
     * DELETE /api/timetable/{slotId} — remove a timetable slot.
     */
    @Transactional
    public void delete(Integer slotId) {
        if (!timetableRepository.existsById(slotId)) {
            throw new RuntimeException("Timetable slot not found: " + slotId);
        }
        timetableRepository.deleteById(slotId);
    }

    // ─── helpers ──────────────────────────────────────────────────────

    private Map<String, Object> describe(String dimension, Timetable t, String message) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("dimension",        dimension);
        m.put("message",          message);
        m.put("existing_slot_id", t.getSlotId());
        m.put("day",              t.getDayOfWeek());
        m.put("start",            t.getStartTime() != null ? t.getStartTime().toString() : null);
        m.put("end",              t.getEndTime()   != null ? t.getEndTime().toString()   : null);
        m.put("module_name",      t.getModule()  != null ? t.getModule().getName()  : null);
        m.put("teacher_name",     teacherName(t));
        m.put("room_name",        roomName(t));
        m.put("section_name",     sectionName(t));
        return m;
    }

    private static String roomName(Timetable t) {
        return t.getRoom() != null && t.getRoom().getName() != null ? t.getRoom().getName() : "?";
    }
    private static String teacherName(Timetable t) {
        return t.getTeacher() != null && t.getTeacher().getFullName() != null
                ? t.getTeacher().getFullName() : "?";
    }
    private static String sectionName(Timetable t) {
        return t.getSection() != null && t.getSection().getName() != null
                ? t.getSection().getName() : "?";
    }
    private static String windowStr(Timetable t) {
        return (t.getStartTime() != null ? t.getStartTime().toString() : "?")
             + "–" + (t.getEndTime() != null ? t.getEndTime().toString() : "?");
    }

    private static LocalTime parseTimeOrNull(Object v) {
        if (v == null) return null;
        try { return LocalTime.parse(v.toString()); }
        catch (Exception e) { return null; }
    }

    private TimetableSlotResponse map(Timetable t) {
        return TimetableSlotResponse.builder()
                .slotId(t.getSlotId())
                .moduleId(t.getModule()  != null ? t.getModule().getModuleId()   : null)
                .moduleName(t.getModule() != null ? t.getModule().getName()       : null)
                .sessionType(t.getSessionType() != null ? t.getSessionType().name() : null)
                .teacherId(t.getTeacher() != null ? t.getTeacher().getUserId()   : null)
                .teacherName(t.getTeacher() != null ? t.getTeacher().getFullName() : null)
                .roomId(t.getRoom()      != null ? t.getRoom().getRoomId()       : null)
                .roomName(t.getRoom()    != null ? t.getRoom().getName()         : null)
                .sectionId(t.getSection() != null ? t.getSection().getSectionId() : null)
                .sectionName(sectionLabel(t))
                .groupId(t.getGroup()    != null ? t.getGroup().getGroupId()     : null)
                .groupName(t.getGroup()  != null ? t.getGroup().getName()        : null)
                .dayOfWeek(t.getDayOfWeek())
                .startTime(t.getStartTime()  != null ? t.getStartTime().toString()  : null)
                .endTime(t.getEndTime()      != null ? t.getEndTime().toString()    : null)
                .build();
    }

    /**
     * Build a readable label for the section column shown in the admin
     * timetable. We deliberately drop the academic-year part because the
     * sections are always named relative to the current curriculum
     * (Y1, Y2 students of the same specialty share the same label). Format:
     *   "Computer Science · A"
     * Falls back to just the letter, or "?", as data thins out.
     */
    private static String sectionLabel(Timetable t) {
        if (t.getSection() == null) return null;
        String letter = t.getSection().getName();
        String specialty = t.getSection().getSpecialty() != null
                ? t.getSection().getSpecialty().getName() : null;
        StringBuilder sb = new StringBuilder();
        if (specialty != null && !specialty.isBlank()) sb.append(specialty);
        if (letter != null && !letter.isBlank()) {
            if (sb.length() > 0) sb.append(" · ");
            sb.append(letter);
        }
        return sb.length() > 0 ? sb.toString() : "?";
    }

    private Integer toInt(Object val) {
        if (val instanceof Integer) return (Integer) val;
        if (val instanceof Number n) return n.intValue();
        return Integer.parseInt(val.toString());
    }
}