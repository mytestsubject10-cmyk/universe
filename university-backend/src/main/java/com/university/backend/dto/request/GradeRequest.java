package com.university.backend.dto.request;

import jakarta.validation.constraints.*;
import java.math.BigDecimal;

public class GradeRequest {

    @NotNull(message = "studentId is required")
    private Integer studentId;

    @NotNull(message = "moduleId is required")
    private Integer moduleId;

    private Integer yearId;

    @NotNull(message = "semester is required")
    @Min(value = 1, message = "semester must be 1 or 2")
    @Max(value = 2, message = "semester must be 1 or 2")
    private Integer semester;

    @DecimalMin("0.00") @DecimalMax("20.00")
    private BigDecimal midtermMark;

    @DecimalMin("0.00") @DecimalMax("20.00")
    private BigDecimal continuousAssessmentMark;

    @DecimalMin("0.00") @DecimalMax("20.00")
    private BigDecimal finalExamMark;

    @DecimalMin("0.00") @DecimalMax("20.00")
    private BigDecimal oralResit;

    @DecimalMin("0.00") @DecimalMax("20.00")
    private BigDecimal writtenResit;

    /**
     * Optional free-text reason for the change. Recorded in grade_history
     * when the final mark moves. Null is fine — the service accepts both.
     */
    private String reason;

    public GradeRequest() {}

    public Integer getStudentId() { return studentId; }
    public void setStudentId(Integer studentId) { this.studentId = studentId; }

    public Integer getModuleId() { return moduleId; }
    public void setModuleId(Integer moduleId) { this.moduleId = moduleId; }

    public Integer getYearId() { return yearId; }
    public void setYearId(Integer yearId) { this.yearId = yearId; }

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

    public String getReason() { return reason; }
    public void setReason(String reason) { this.reason = reason; }

}
