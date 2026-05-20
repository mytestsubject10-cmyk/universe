package com.university.backend.entity;

import jakarta.persistence.*;
import java.math.BigDecimal;
import java.time.LocalDateTime;

@Entity
@Table(name = "grades", schema = "uni_sys")
public class Grade {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    @Column(name = "grade_id")
    private Integer gradeId;

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "student_id", nullable = false)
    private User student;

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "module_id", nullable = false)
    private Module module;

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "year_id", nullable = false)
    private AcademicYear year;

    @Column(name = "semester", nullable = false)
    private Integer semester;

    @Column(name = "midterm_mark", precision = 4, scale = 2)
    private BigDecimal midtermMark;

    @Column(name = "assiduity_mark", precision = 4, scale = 2)
private BigDecimal continuousAssessmentMark;

    @Column(name = "final_exam_mark", precision = 4, scale = 2)
    private BigDecimal finalExamMark;

    @Column(name = "oral_rattrapage", precision = 4, scale = 2)
private BigDecimal oralResit;

    @Column(name = "written_rattrapage", precision = 4, scale = 2)
private BigDecimal writtenResit;

    @Column(name = "final_mark", precision = 4, scale = 2, insertable = false, updatable = false)
    private BigDecimal finalMark;

    @Column(name = "is_deleted", nullable = false)
    private boolean deleted = false;

    @Column(name = "updated_at")
    private LocalDateTime updatedAt;

    public Grade() {}

    public Integer getGradeId() { return gradeId; }
    public void setGradeId(Integer gradeId) { this.gradeId = gradeId; }

    public User getStudent() { return student; }
    public void setStudent(User student) { this.student = student; }

    public Module getModule() { return module; }
    public void setModule(Module module) { this.module = module; }

    public AcademicYear getYear() { return year; }
    public void setYear(AcademicYear year) { this.year = year; }

    public Integer getSemester() { return semester; }
    public void setSemester(Integer semester) { this.semester = semester; }

    public BigDecimal getMidtermMark() { return midtermMark; }
    public void setMidtermMark(BigDecimal midtermMark) { this.midtermMark = midtermMark; }

    public BigDecimal getContinuousAssessmentMark() { return continuousAssessmentMark; }
    public void setContinuousAssessmentMark(BigDecimal continuousAssessmentMark) { this.continuousAssessmentMark = continuousAssessmentMark; }

    public BigDecimal getFinalExamMark() { return finalExamMark; }
    public void setFinalExamMark(BigDecimal finalExamMark) { this.finalExamMark = finalExamMark; }

    public BigDecimal getOralResit() { return oralResit; }
    public void setOralResit(BigDecimal oralResit) { this.oralResit = oralResit; }

    public BigDecimal getWrittenResit() { return writtenResit; }
    public void setWrittenResit(BigDecimal writtenResit) { this.writtenResit = writtenResit; }

    public BigDecimal getFinalMark() { return finalMark; }
    public void setFinalMark(BigDecimal finalMark) { this.finalMark = finalMark; }

    public boolean isDeleted() { return deleted; }
    public void setDeleted(boolean deleted) { this.deleted = deleted; }

    public LocalDateTime getUpdatedAt() { return updatedAt; }
    public void setUpdatedAt(LocalDateTime updatedAt) { this.updatedAt = updatedAt; }

}
