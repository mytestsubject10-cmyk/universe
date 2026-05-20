package com.university.backend.entity;

import jakarta.persistence.*;
import java.time.LocalDateTime;

@Entity
@Table(name = "enrollments", schema = "uni_sys")
public class Enrollment {

    @Id @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Integer enrollmentId;

    @ManyToOne @JoinColumn(name = "student_id")
    private User student;

    @ManyToOne @JoinColumn(name = "module_id")
    private Module module;

    @ManyToOne @JoinColumn(name = "academic_year_id")
private AcademicYear academicYear;

    private LocalDateTime enrolledAt;
    private LocalDateTime updatedAt;

    public Enrollment() {}

    public Integer getEnrollmentId() { return enrollmentId; }
    public void setEnrollmentId(Integer enrollmentId) { this.enrollmentId = enrollmentId; }

    public User getStudent() { return student; }
    public void setStudent(User student) { this.student = student; }

    public Module getModule() { return module; }
    public void setModule(Module module) { this.module = module; }

    public AcademicYear getAcademicYear() { return academicYear; }
    public void setAcademicYear(AcademicYear academicYear) { this.academicYear = academicYear; }

    public LocalDateTime getEnrolledAt() { return enrolledAt; }
    public void setEnrolledAt(LocalDateTime enrolledAt) { this.enrolledAt = enrolledAt; }

    public LocalDateTime getUpdatedAt() { return updatedAt; }
    public void setUpdatedAt(LocalDateTime updatedAt) { this.updatedAt = updatedAt; }

}
