package com.university.backend.service;

import com.university.backend.dto.response.*;
import com.university.backend.entity.*;
import com.university.backend.entity.Module;
import com.university.backend.repository.*;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import java.util.*;
import java.util.stream.Collectors;

@Service
public class TeacherService {

    private final TeacherProfileRepository teacherProfileRepository;
    private final TimetableRepository timetableRepository;
    private final GradeRepository gradeRepository;
    private final NotificationRepository notificationRepository;
    private final EnrollmentRepository enrollmentRepository;
    private final GradeSubmissionRequestRepository gradeSubmissionRequestRepository;

    public TeacherService(TeacherProfileRepository teacherProfileRepository,
                          TimetableRepository timetableRepository,
                          GradeRepository gradeRepository,
                          NotificationRepository notificationRepository,
                          EnrollmentRepository enrollmentRepository,
                          GradeSubmissionRequestRepository gradeSubmissionRequestRepository) {
        this.teacherProfileRepository = teacherProfileRepository;
        this.timetableRepository = timetableRepository;
        this.gradeRepository = gradeRepository;
        this.notificationRepository = notificationRepository;
        this.enrollmentRepository = enrollmentRepository;
        this.gradeSubmissionRequestRepository = gradeSubmissionRequestRepository;
    }


    public TeacherProfileResponse getProfile(Integer userId) {
        TeacherProfile tp = teacherProfileRepository.findByUserUserId(userId)
                .orElseThrow(() -> new RuntimeException("Teacher profile not found"));
        User user = tp.getUser();
        return TeacherProfileResponse.builder()
                .userId(userId)
                .username(user.getUsername())
                .fullName(user.getFullName())
                .email(user.getEmail())
                .department(tp.getDepartment())
                .academicRank(tp.getAcademicRank() != null ? tp.getAcademicRank().name() : null)
                .officeLocation(tp.getOfficeLocation())
                .officeNumber(tp.getOfficeNumber())
                .researchArea(tp.getResearchArea())
                .bioExtended(tp.getBioExtended())
                .personalWebsite(tp.getPersonalWebsite())
                .build();
    }

    public List<ModuleResponse> getMyModules(Integer userId) {
        List<Timetable> slots = timetableRepository.findByTeacherUserId(userId);
        // Index slots by moduleId. When multiple slots exist for the same
        // module (lecture + tutorial + practical for different groups), we
        // want exactly ONE card on the dashboard, and we want it to carry
        // a real section name when at least one slot has one — so we keep
        // the FIRST slot whose section is non-null, falling back to the
        // first slot of any kind.
        Map<Integer, Timetable> byModule = new LinkedHashMap<>();
        for (Timetable slot : slots) {
            if (slot.getModule() == null) continue;
            Integer mid = slot.getModule().getModuleId();
            Timetable kept = byModule.get(mid);
            if (kept == null
                    || (kept.getSection() == null && slot.getSection() != null)) {
                byModule.put(mid, slot);
            }
        }
        List<ModuleResponse> result = new ArrayList<>();
        for (Timetable t : byModule.values()) {
            Module m = t.getModule();
            int studentCount = enrollmentRepository.findByModuleModuleId(m.getModuleId()).size();
            result.add(ModuleResponse.builder()
                    .moduleId(m.getModuleId())
                    .name(m.getName())
                    .code(m.getCode())
                    .description(m.getDescription())
                    .sectionName(t.getSection() != null ? t.getSection().getName() : null)
                    .specialtyName(t.getSection() != null && t.getSection().getSpecialty() != null
                            ? t.getSection().getSpecialty().getName() : null)
                    .studentCount(studentCount)
                    .build());
        }
        return result;
    }

    public List<GradeResponse> getModuleGrades(Integer moduleId) {
        return gradeRepository.findByModuleModuleIdAndDeletedFalse(moduleId)
                .stream()
                .map(g -> GradeResponse.builder()
                        .gradeId(g.getGradeId())
                        .studentId(g.getStudent() != null ? g.getStudent().getUserId() : null)
                        .studentName(g.getStudent() != null ? g.getStudent().getFullName() : null)
                        .moduleId(moduleId)
                        .moduleName(g.getModule() != null ? g.getModule().getName() : null)
                        .semester(g.getSemester())
                        .academicPeriod(g.getYear() != null ? g.getYear().getLabel() : null)
                        .midtermMark(g.getMidtermMark())
                        .continuousAssessmentMark(g.getContinuousAssessmentMark())
                        .finalExamMark(g.getFinalExamMark())
                        .oralResit(g.getOralResit())
                        .writtenResit(g.getWrittenResit())
                        .finalMark(g.getFinalMark())
                        .isDeleted(false)
                        .build())
                .collect(Collectors.toList());
    }
@Transactional(readOnly = true)
public Map<String, Object> getDashboard(Integer userId) {
        List<ModuleResponse> modules = getMyModules(userId);
        String today = java.time.DayOfWeek.from(java.time.LocalDate.now())
                .getDisplayName(java.time.format.TextStyle.FULL, java.util.Locale.ENGLISH);
        List<TimetableSlotResponse> todaySessions = timetableRepository.findByTeacherUserId(userId)
                .stream()
                .filter(t -> today.equalsIgnoreCase(t.getDayOfWeek()))
                .map(t -> TimetableSlotResponse.builder()
                        .slotId(t.getSlotId())
                        .moduleId(t.getModule() != null ? t.getModule().getModuleId() : null)
                        .moduleName(t.getModule() != null ? t.getModule().getName() : null)
                        .sessionType(t.getSessionType() != null ? t.getSessionType().name() : null)
                        .roomId(t.getRoom() != null ? t.getRoom().getRoomId() : null)
                        .roomName(t.getRoom() != null ? t.getRoom().getName() : null)
                        .dayOfWeek(t.getDayOfWeek())
                        .startTime(t.getStartTime() != null ? t.getStartTime().toString() : null)
                        .endTime(t.getEndTime() != null ? t.getEndTime().toString() : null)
                        .build())
                .collect(Collectors.toList());

        List<NotificationResponse> notifications = notificationRepository.findByUserUserId(userId)
                .stream().limit(5).map(n -> NotificationResponse.builder()
                        .notificationId(n.getNotificationId())
                        .title(n.getTitle()).body(n.getBody()).type(n.getType())
                        .isRead(n.isRead()).createdAt(n.getCreatedAt()).build())
                .collect(Collectors.toList());

        // Count DISTINCT students across the teacher's modules. Per-module
        // student_count would double-count anyone enrolled in more than one
        // of this teacher's modules (the common case — a CS Y1 cohort is in
        // every CS Y1 module).
        Set<Integer> uniqueStudents = new HashSet<>();
        for (ModuleResponse m : modules) {
            enrollmentRepository.findByModuleModuleId(m.getModuleId())
                    .forEach(e -> {
                        if (e.getStudent() != null && e.getStudent().getUserId() != null) {
                            uniqueStudents.add(e.getStudent().getUserId());
                        }
                    });
        }

        // ── Grade Submission Requests (new workflow) ─────────────────────────
        // "Pending grades" on the dashboard now means: the admin has formally
        // requested that the teacher finalise grades, and at least one such
        // request is still PENDING.  While no request exists, we return null
        // so the hero widget shows "—" (no obligation yet).
        //
        // We still compute the raw incomplete count per request so teachers
        // can see progress, but the headline number is the request count,
        // not the raw student count.  This avoids the teacher seeing a non-zero
        // number the whole semester before the admin has opened grading.

        List<GradeSubmissionRequest> pendingRequests =
            gradeSubmissionRequestRepository
                .findByTeacherUserIdAndStatus(userId, GradeSubmissionRequest.Status.PENDING);

        // Count how many students still need marks across ALL pending requests.
        // This is the number shown inside the hero widget.
        int studentsToGrade = 0;
        for (GradeSubmissionRequest req : pendingRequests) {
            long enrolled = enrollmentRepository.findByModuleModuleId(
                                req.getModule().getModuleId()).size();
            long graded = gradeRepository
                    .findByModuleModuleIdAndDeletedFalse(req.getModule().getModuleId())
                    .stream()
                    .filter(g -> g.getSemester().equals(req.getSemester())
                              && g.getFinalMark() != null)
                    .count();
            studentsToGrade += (int) Math.max(0, enrolled - graded);
        }

        // Serialise the open requests for the Grade Entry page banner
        List<Map<String, Object>> requestList = pendingRequests.stream()
            .map(r -> {
                Map<String, Object> rm = new LinkedHashMap<>();
                rm.put("id",          r.getId());
                rm.put("module_id",   r.getModule().getModuleId());
                rm.put("module_name", r.getModule().getName());
                rm.put("semester",    r.getSemester());
                rm.put("deadline",    r.getDeadline() != null ? r.getDeadline().toString() : null);
                rm.put("status",      r.getStatus().name());
                return rm;
            })
            .collect(Collectors.toList());

        Map<String, Object> dash = new LinkedHashMap<>();
        dash.put("modules", modules);
        dash.put("today_sessions", todaySessions);
        dash.put("total_unique_students", uniqueStudents.size());
        // null  → no submission request issued yet (widget shows "—")
        // 0..N  → admin has opened grading; N students still need marks
        dash.put("pending_grade_entries", pendingRequests.isEmpty() ? null : studentsToGrade);
        dash.put("pending_request_count", pendingRequests.size());
        dash.put("grade_submission_requests", requestList);
        dash.put("recent_notifications", notifications);
        return dash;
    }
}