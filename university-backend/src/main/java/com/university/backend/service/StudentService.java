package com.university.backend.service;

import com.university.backend.dto.response.*;
import com.university.backend.entity.*;
import com.university.backend.repository.*;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.*;
import java.util.stream.Collectors;

@Service
@Transactional(readOnly = true)  // keeps the Hibernate session open across the whole method,
                                 // so we can walk lazy associations (StudentProfile -> Section
                                 // -> Specialty / Year, and StudentProfile -> Group) without
                                 // hitting LazyInitializationException.
public class StudentService {

    private final UserRepository userRepository;
    private final StudentProfileRepository studentProfileRepository;
    private final GradeRepository gradeRepository;
    private final TimetableRepository timetableRepository;
    private final AnnouncementRepository announcementRepository;
    private final NotificationRepository notificationRepository;

    public StudentService(UserRepository userRepository, StudentProfileRepository studentProfileRepository, GradeRepository gradeRepository, TimetableRepository timetableRepository, AnnouncementRepository announcementRepository, NotificationRepository notificationRepository) {
        this.userRepository = userRepository;
        this.studentProfileRepository = studentProfileRepository;
        this.gradeRepository = gradeRepository;
        this.timetableRepository = timetableRepository;
        this.announcementRepository = announcementRepository;
        this.notificationRepository = notificationRepository;
    }


    public StudentProfileResponse getProfile(Integer userId) {
        User user = userRepository.findById(userId)
                .orElseThrow(() -> new RuntimeException("User not found"));
        StudentProfile sp = studentProfileRepository.findByUserUserId(userId).orElse(null);

        StudentProfileResponse.StudentProfileResponseBuilder b = StudentProfileResponse.builder()
                .userId(user.getUserId())
                .username(user.getUsername())
                .fullName(user.getFullName())
                .email(user.getEmail())
                .profileImageUrl(user.getProfileImageUrl());

        if (sp != null) {
            b.studentIdNumber(sp.getStudentIdNumber())
             .enrollmentStatus(sp.getEnrollmentStatus())
             .isDelegate(sp.isDelegate());
            if (sp.getSection() != null) {
                Section sec = sp.getSection();
                b.sectionId(sec.getSectionId())
                 .sectionName(sec.getName());
                if (sec.getSpecialty() != null) {
                    b.specialtyId(sec.getSpecialty().getSpecialtyId())
                     .specialtyName(sec.getSpecialty().getName());
                }
                if (sec.getYear() != null) {
                    b.academicYear(sec.getYear().getLabel());
                }
            }
            if (sp.getGroup() != null) {
                b.groupName(sp.getGroup().getName());
            }
        }
        return b.build();
    }

    public Map<String, Object> getDashboard(Integer userId) {
        StudentProfileResponse profile = getProfile(userId);

        // Today's timetable slots (if section is known)
        List<TimetableSlotResponse> todaySessions = Collections.emptyList();
        StudentProfile sp = studentProfileRepository.findByUserUserId(userId).orElse(null);
        if (sp != null && sp.getSection() != null) {
            String today = java.time.DayOfWeek.from(java.time.LocalDate.now())
                    .getDisplayName(java.time.format.TextStyle.FULL, java.util.Locale.ENGLISH);
            todaySessions = timetableRepository
                    .findBySectionSectionId(sp.getSection().getSectionId())
                    .stream()
                    .filter(t -> today.equalsIgnoreCase(t.getDayOfWeek()))
                    .map(this::mapTimetable)
                    .collect(Collectors.toList());
        }

        // Recent grades
        List<GradeResponse> recentGrades = gradeRepository.findByStudentUserIdAndDeletedFalse(userId)
                .stream()
                .limit(3)
                .map(this::mapGrade)
                .collect(Collectors.toList());

        // Announcements
        List<AnnouncementResponse> announcements = announcementRepository.findByIsBroadcastTrue()
                .stream()
                .sorted(Comparator.comparing(Announcement::getCreatedAt, Comparator.nullsLast(Comparator.reverseOrder())))
                .limit(5)
                .map(this::mapAnnouncement)
                .collect(Collectors.toList());

        // Notifications: the 5 most recent + the unread count.
        // Unread count drives the bell-icon badge in the UI; the recent list
        // populates the notifications dropdown without a second round trip.
        List<Notification> allNotifs = notificationRepository.findByUserUserId(userId);
        long unreadCount = notificationRepository
                .findByUserUserIdAndReadFalse(userId)
                .size();
        List<Map<String, Object>> recentNotifs = allNotifs.stream()
                .sorted(Comparator.comparing(Notification::getCreatedAt,
                        Comparator.nullsLast(Comparator.reverseOrder())))
                .limit(5)
                .map(this::mapNotification)
                .collect(Collectors.toList());

        Map<String, Object> dashboard = new LinkedHashMap<>();
        dashboard.put("profile", profile);
        dashboard.put("today_sessions", todaySessions);
        dashboard.put("recent_grades", recentGrades);
        dashboard.put("upcoming_deadlines", Collections.emptyList());
        dashboard.put("recent_announcements", announcements);
        dashboard.put("unread_notifications_count", unreadCount);
        dashboard.put("recent_notifications", recentNotifs);
        return dashboard;
    }

    private Map<String, Object> mapNotification(Notification n) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("notification_id", n.getNotificationId());
        m.put("title",           n.getTitle());
        m.put("body",            n.getBody());
        m.put("type",            n.getType());
        m.put("is_read",         n.isRead());
        m.put("created_at",      n.getCreatedAt());
        return m;
    }

    private TimetableSlotResponse mapTimetable(com.university.backend.entity.Timetable t) {
        return TimetableSlotResponse.builder()
                .slotId(t.getSlotId())
                .moduleId(t.getModule() != null ? t.getModule().getModuleId() : null)
                .moduleName(t.getModule() != null ? t.getModule().getName() : null)
                .sessionType(t.getSessionType() != null ? t.getSessionType().name() : null)
                .teacherId(t.getTeacher() != null ? t.getTeacher().getUserId() : null)
                .teacherName(t.getTeacher() != null ? t.getTeacher().getFullName() : null)
                .roomId(t.getRoom() != null ? t.getRoom().getRoomId() : null)
                .roomName(t.getRoom() != null ? t.getRoom().getName() : null)
                .dayOfWeek(t.getDayOfWeek())
                .startTime(t.getStartTime() != null ? t.getStartTime().toString() : null)
                .endTime(t.getEndTime() != null ? t.getEndTime().toString() : null)
                .build();
    }

    private GradeResponse mapGrade(Grade g) {
        return GradeResponse.builder()
                .gradeId(g.getGradeId())
                .studentId(g.getStudent() != null ? g.getStudent().getUserId() : null)
                .studentName(g.getStudent() != null ? g.getStudent().getFullName() : null)
                .moduleId(g.getModule() != null ? g.getModule().getModuleId() : null)
                .moduleName(g.getModule() != null ? g.getModule().getName() : null)
                .semester(g.getSemester())
                .academicPeriod(g.getYear() != null ? g.getYear().getLabel() : null)
                .midtermMark(g.getMidtermMark())
                .continuousAssessmentMark(g.getContinuousAssessmentMark())
                .finalExamMark(g.getFinalExamMark())
                .oralResit(g.getOralResit())
                .writtenResit(g.getWrittenResit())
                .finalMark(g.getFinalMark())
                .isDeleted(g.isDeleted())
                .build();
    }

    private AnnouncementResponse mapAnnouncement(Announcement a) {
        return AnnouncementResponse.builder()
                .announcementId(a.getAnnouncementId())
                .senderId(a.getSender() != null ? a.getSender().getUserId() : null)
                .senderName(a.getSender() != null ? a.getSender().getFullName() : null)
                .senderRole(a.getSender() != null ? a.getSender().getRole().name() : null)
                .title(a.getTitle())
                .message(a.getMessage())
                .isBroadcast(a.isBroadcast())
                .isPinned(a.isPinned())
                .visibilityLevel(a.getVisibilityLevel() != null ? a.getVisibilityLevel().name() : null)
                .targetGroupId(a.getTargetGroupId())
                .targetSectionId(a.getTargetSectionId())
                .targetSpecialtyId(a.getTargetSpecialtyId())
                .createdAt(a.getCreatedAt())
                .build();
    }
}