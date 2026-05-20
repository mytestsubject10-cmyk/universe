package com.university.backend.entity;

import jakarta.persistence.*;

import java.math.BigDecimal;
import java.time.LocalDateTime;

/**
 * Audit row for grade changes. Inserted by GradeService whenever a grade's
 * computed final mark changes — including create, edit, delete, and undelete.
 *
 * Schema is intentionally minimal (only final_mark old/new) per the existing
 * DB definition. If you need the per-component breakdown (midterm, CA, etc.)
 * later, add columns and migrate.
 */
@Entity
@Table(name = "grade_history", schema = "uni_sys")
public class GradeHistory {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    @Column(name = "history_id")
    private Integer historyId;

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "grade_id")
    private Grade grade;

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "changed_by")
    private User changedBy;

    @Column(name = "old_final_mark", precision = 4, scale = 2)
    private BigDecimal oldFinalMark;

    @Column(name = "new_final_mark", precision = 4, scale = 2)
    private BigDecimal newFinalMark;

    /**
     * Free-text reason. Optional. We also use a small set of conventional
     * markers so admins can filter the log: "[CREATED]", "[DELETED]",
     * "[RESTORED]". Anything else is treated as a teacher-supplied reason.
     */
    @Column(name = "change_reason", columnDefinition = "text")
    private String changeReason;

    @Column(name = "changed_at")
    private LocalDateTime changedAt;

    public GradeHistory() {}

    public Integer getHistoryId() { return historyId; }
    public void setHistoryId(Integer historyId) { this.historyId = historyId; }

    public Grade getGrade() { return grade; }
    public void setGrade(Grade grade) { this.grade = grade; }

    public User getChangedBy() { return changedBy; }
    public void setChangedBy(User changedBy) { this.changedBy = changedBy; }

    public BigDecimal getOldFinalMark() { return oldFinalMark; }
    public void setOldFinalMark(BigDecimal oldFinalMark) { this.oldFinalMark = oldFinalMark; }

    public BigDecimal getNewFinalMark() { return newFinalMark; }
    public void setNewFinalMark(BigDecimal newFinalMark) { this.newFinalMark = newFinalMark; }

    public String getChangeReason() { return changeReason; }
    public void setChangeReason(String changeReason) { this.changeReason = changeReason; }

    public LocalDateTime getChangedAt() { return changedAt; }
    public void setChangedAt(LocalDateTime changedAt) { this.changedAt = changedAt; }

}
