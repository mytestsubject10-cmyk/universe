package com.university.backend.entity;

import jakarta.persistence.*;
import java.time.LocalDateTime;

/**
 * Represents an admin's request for a teacher to finalise and submit grades
 * for a specific module + semester combination.
 *
 * Lifecycle:
 *   PENDING  → admin created the request, teacher has been notified
 *   DONE     → all students in that module/semester have a non-null final_mark
 *              (computed automatically by the backend on each grade save)
 *
 * The admin panel can create these; teachers see them on their dashboard
 * and Grade Entry page.  Until a request exists, the "Pending Grades" widget
 * on the teacher dashboard shows "—" (no obligation yet).
 */
@Entity
@Table(name = "grade_submission_requests", schema = "uni_sys",
       uniqueConstraints = @UniqueConstraint(columnNames = {"teacher_id","module_id","semester"}))
public class GradeSubmissionRequest {

    public enum Status { PENDING, DONE }

    @Id @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Integer id;

    /** The teacher who owns this request. */
    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "teacher_id", nullable = false)
    private User teacher;

    /** The module whose grades must be submitted. */
    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "module_id", nullable = false)
    private Module module;

    @Column(nullable = false)
    private Integer semester;

    /** Optional deadline set by the admin. */
    @Column(name = "deadline")
    private LocalDateTime deadline;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 20)
    private Status status = Status.PENDING;

    /** Admin who issued this request. */
    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "created_by")
    private User createdBy;

    @Column(name = "created_at", nullable = false, updatable = false)
    private LocalDateTime createdAt = LocalDateTime.now();

    @Column(name = "completed_at")
    private LocalDateTime completedAt;

    public GradeSubmissionRequest() {}

    // ── Getters / Setters ────────────────────────────────────────────────────

    public Integer getId() { return id; }

    public User getTeacher() { return teacher; }
    public void setTeacher(User teacher) { this.teacher = teacher; }

    public Module getModule() { return module; }
    public void setModule(Module module) { this.module = module; }

    public Integer getSemester() { return semester; }
    public void setSemester(Integer semester) { this.semester = semester; }

    public LocalDateTime getDeadline() { return deadline; }
    public void setDeadline(LocalDateTime deadline) { this.deadline = deadline; }

    public Status getStatus() { return status; }
    public void setStatus(Status status) { this.status = status; }

    public User getCreatedBy() { return createdBy; }
    public void setCreatedBy(User createdBy) { this.createdBy = createdBy; }

    public LocalDateTime getCreatedAt() { return createdAt; }

    public LocalDateTime getCompletedAt() { return completedAt; }
    public void setCompletedAt(LocalDateTime completedAt) { this.completedAt = completedAt; }
}
