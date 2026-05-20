package com.university.backend.dto.response;

import com.fasterxml.jackson.annotation.JsonProperty;
import java.math.BigDecimal;

/**
 * What the grade-entry table and the student gradebook see for a single
 * (student, module, year, semester) row.
 *
 * The new fields at the bottom — {@code presenceMark}, {@code absenceCount},
 * {@code needsResit} — are not stored on the grade row. They're computed on
 * the fly when the response is built so they always reflect the latest
 * attendance + class-average state.
 */
public class GradeResponse {
    private Integer gradeId;
    private Integer studentId;
    private String studentName;
    private String studentNumber;
    /** Group NUMBER (1, 2, …) of the student's enrolled group. Null if the
     *  student has no profile row or no group assigned. Used by the grade-
     *  entry page to filter rows per-group without an extra round-trip. */
    private Integer groupNumber;
    /** Section name of the student (e.g. "A", "B"). Same nullability rules
     *  as groupNumber. Note: this is the STUDENT's section, distinct from
     *  any section attached to the module/timetable slot. */
    private String studentSectionName;
    private Integer moduleId;
    private String moduleName;
    private Integer coefficient;
    private Integer semester;
    private Integer yearId;
    private String academicPeriod;
    private BigDecimal midtermMark;
    private BigDecimal continuousAssessmentMark;   // a.k.a. TD mark
    private BigDecimal finalExamMark;
    private BigDecimal oralResit;
    private BigDecimal writtenResit;
    private BigDecimal finalMark;

    // ── Derived fields ────────────────────────────────────────────────────
    /** Number of countable absences (ABSENT, EXCUSED, PENDING_REVIEW)
     *  the student has accumulated in this module/year/semester. */
    private Integer absenceCount;
    /** Presence mark /20. Spec: 0 once absences > 4, otherwise 20. */
    private BigDecimal presenceMark;
    /** True when {@code finalMark < 0.6 × class_average} for the same
     *  (module, year, semester). Class average is computed across all
     *  graded students who share the cohort — older promos do not bleed
     *  in because they sit in different year_id rows. */
    private Boolean needsResit;

    @JsonProperty("is_deleted")
    private boolean isDeleted;

    private GradeResponse() {}

    public static Builder builder() { return new Builder(); }

    public static class Builder {
        private final GradeResponse r = new GradeResponse();
        public Builder gradeId(Integer v) { r.gradeId = v; return this; }
        public Builder studentId(Integer v) { r.studentId = v; return this; }
        public Builder studentName(String v) { r.studentName = v; return this; }
        public Builder studentNumber(String v) { r.studentNumber = v; return this; }
        public Builder groupNumber(Integer v) { r.groupNumber = v; return this; }
        public Builder studentSectionName(String v) { r.studentSectionName = v; return this; }
        public Builder moduleId(Integer v) { r.moduleId = v; return this; }
        public Builder moduleName(String v) { r.moduleName = v; return this; }
        public Builder coefficient(Integer v) { r.coefficient = v; return this; }
        public Builder semester(Integer v) { r.semester = v; return this; }
        public Builder yearId(Integer v) { r.yearId = v; return this; }
        public Builder academicPeriod(String v) { r.academicPeriod = v; return this; }
        public Builder midtermMark(BigDecimal v) { r.midtermMark = v; return this; }
        public Builder continuousAssessmentMark(BigDecimal v) { r.continuousAssessmentMark = v; return this; }
        public Builder finalExamMark(BigDecimal v) { r.finalExamMark = v; return this; }
        public Builder oralResit(BigDecimal v) { r.oralResit = v; return this; }
        public Builder writtenResit(BigDecimal v) { r.writtenResit = v; return this; }
        public Builder finalMark(BigDecimal v) { r.finalMark = v; return this; }
        public Builder absenceCount(Integer v) { r.absenceCount = v; return this; }
        public Builder presenceMark(BigDecimal v) { r.presenceMark = v; return this; }
        public Builder needsResit(Boolean v) { r.needsResit = v; return this; }
        public Builder isDeleted(boolean v) { r.isDeleted = v; return this; }
        public GradeResponse build() { return r; }
    }

    public Integer getGradeId() { return gradeId; }
    public Integer getStudentId() { return studentId; }
    public String getStudentName() { return studentName; }
    public String getStudentNumber() { return studentNumber; }
    public Integer getGroupNumber() { return groupNumber; }
    public String getStudentSectionName() { return studentSectionName; }
    public Integer getModuleId() { return moduleId; }
    public String getModuleName() { return moduleName; }
    public Integer getCoefficient() { return coefficient; }
    public Integer getSemester() { return semester; }
    public Integer getYearId() { return yearId; }
    public String getAcademicPeriod() { return academicPeriod; }
    public BigDecimal getMidtermMark() { return midtermMark; }
    public BigDecimal getContinuousAssessmentMark() { return continuousAssessmentMark; }
    public BigDecimal getFinalExamMark() { return finalExamMark; }
    public BigDecimal getOralResit() { return oralResit; }
    public BigDecimal getWrittenResit() { return writtenResit; }
    public BigDecimal getFinalMark() { return finalMark; }
    public Integer getAbsenceCount() { return absenceCount; }
    public BigDecimal getPresenceMark() { return presenceMark; }
    public Boolean getNeedsResit() { return needsResit; }
    public boolean isDeleted() { return isDeleted; }
}
