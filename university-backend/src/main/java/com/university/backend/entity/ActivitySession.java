package com.university.backend.entity;

import com.university.backend.enums.SessionType;
import jakarta.persistence.*;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;
import java.time.LocalDateTime;

@Entity
@Table(name = "activity_sessions", schema = "uni_sys")
public class ActivitySession {

    @Id @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Integer sessionId;

    @ManyToOne @JoinColumn(name = "module_id")
    private Module module;

    @ManyToOne @JoinColumn(name = "teacher_id")
    private User teacher;

    @ManyToOne @JoinColumn(name = "room_id")
    private Room room;

    @ManyToOne @JoinColumn(name = "group_id")
    private StudentGroup group;

    @Column(nullable = false)
    private LocalDateTime startTime;

    @Column(nullable = false)
    private LocalDateTime endTime;

    @Enumerated(EnumType.STRING)
    @JdbcTypeCode(SqlTypes.NAMED_ENUM)
    private SessionType sessionType;

    @Column(columnDefinition = "text")
    private String qrToken;

    private LocalDateTime qrExpiry;

    private boolean isCancelled = false;

    @Column(columnDefinition = "text")
    private String cancelReason;

    private Integer timetableSlotId;
    private LocalDateTime updatedAt;

    /**
     * Set true by the scheduler once the session has ended and its attendance
     * has been finalized — i.e. enrolled students who never scanned were
     * marked ABSENT (or UNMARKED_PRESENT if the teacher never opened a QR).
     */
    @Column(name = "attendance_finalized", nullable = false)
    private boolean attendanceFinalized = false;

    public ActivitySession() {}

    public Integer getSessionId() { return sessionId; }
    public void setSessionId(Integer sessionId) { this.sessionId = sessionId; }

    public Module getModule() { return module; }
    public void setModule(Module module) { this.module = module; }

    public User getTeacher() { return teacher; }
    public void setTeacher(User teacher) { this.teacher = teacher; }

    public Room getRoom() { return room; }
    public void setRoom(Room room) { this.room = room; }

    public StudentGroup getGroup() { return group; }
    public void setGroup(StudentGroup group) { this.group = group; }

    public LocalDateTime getStartTime() { return startTime; }
    public void setStartTime(LocalDateTime startTime) { this.startTime = startTime; }

    public LocalDateTime getEndTime() { return endTime; }
    public void setEndTime(LocalDateTime endTime) { this.endTime = endTime; }

    public SessionType getSessionType() { return sessionType; }
    public void setSessionType(SessionType sessionType) { this.sessionType = sessionType; }

    public String getQrToken() { return qrToken; }
    public void setQrToken(String qrToken) { this.qrToken = qrToken; }

    public LocalDateTime getQrExpiry() { return qrExpiry; }
    public void setQrExpiry(LocalDateTime qrExpiry) { this.qrExpiry = qrExpiry; }

    public boolean isCancelled() { return isCancelled; }
    public void setCancelled(boolean cancelled) { this.isCancelled = cancelled; }

    public String getCancelReason() { return cancelReason; }
    public void setCancelReason(String cancelReason) { this.cancelReason = cancelReason; }

    public Integer getTimetableSlotId() { return timetableSlotId; }
    public void setTimetableSlotId(Integer timetableSlotId) { this.timetableSlotId = timetableSlotId; }

    public LocalDateTime getUpdatedAt() { return updatedAt; }
    public void setUpdatedAt(LocalDateTime updatedAt) { this.updatedAt = updatedAt; }

    public boolean isAttendanceFinalized() { return attendanceFinalized; }
    public void setAttendanceFinalized(boolean attendanceFinalized) { this.attendanceFinalized = attendanceFinalized; }

}
