package com.university.backend.entity;

import com.fasterxml.jackson.databind.annotation.JsonSerialize;
import com.university.backend.config.SignedUploadUrlSerializer;
import jakarta.persistence.*;
import java.time.LocalDateTime;

@Entity
@Table(name = "attendance", schema = "uni_sys")
public class Attendance {

    @Id @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Integer attendanceId;

    @ManyToOne @JoinColumn(name = "session_id")
    private ActivitySession session;

    @ManyToOne @JoinColumn(name = "student_id")
    private User student;

    /**
     * Status values:
     *  PRESENT          — student scanned the QR, or teacher manually marked them
     *  ABSENT           — teacher opened a QR session, student never scanned
     *  UNMARKED_PRESENT — teacher never opened a QR, so we credit the student
     *                     as present-by-default but flag it for admin review
     *  EXCUSED          — manually set by teacher/admin (justified absence)
     *  LATE             — manually set
     */
    @Column(length = 20)
    private String status = "PRESENT";

    private LocalDateTime markedAt;
    private Integer markedBy;
    private boolean justified = false;
    private String justificationDetails;

    /** Signed at serialization time — see SignedUploadUrlSerializer. */
    @JsonSerialize(using = SignedUploadUrlSerializer.class)
    private String documentPath;

    public Attendance() {}

    public Integer getAttendanceId() { return attendanceId; }
    public void setAttendanceId(Integer attendanceId) { this.attendanceId = attendanceId; }

    public ActivitySession getSession() { return session; }
    public void setSession(ActivitySession session) { this.session = session; }

    public User getStudent() { return student; }
    public void setStudent(User student) { this.student = student; }

    public String getStatus() { return status; }
    public void setStatus(String status) { this.status = status; }

    public LocalDateTime getMarkedAt() { return markedAt; }
    public void setMarkedAt(LocalDateTime markedAt) { this.markedAt = markedAt; }

    public Integer getMarkedBy() { return markedBy; }
    public void setMarkedBy(Integer markedBy) { this.markedBy = markedBy; }

    public boolean isJustified() { return justified; }
    public void setJustified(boolean justified) { this.justified = justified; }

    public String getJustificationDetails() { return justificationDetails; }
    public void setJustificationDetails(String justificationDetails) { this.justificationDetails = justificationDetails; }

    public String getDocumentPath() { return documentPath; }
    public void setDocumentPath(String documentPath) { this.documentPath = documentPath; }

}
