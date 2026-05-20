package com.university.backend.entity;

import jakarta.persistence.*;
import java.time.LocalDateTime;

@Entity
@Table(name = "curriculum", schema = "uni_sys")
public class Curriculum {

    @Id @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Integer curriculumId;

    @ManyToOne @JoinColumn(name = "year_id")
    private AcademicYear academicYear;

    @ManyToOne @JoinColumn(name = "specialty_id")
    private Specialty specialty;

    @ManyToOne @JoinColumn(name = "module_id")
    private Module module;

    private Integer semester;

    /** Formation year within the degree (1 = 1st year, 2 = 2nd year, …) */
    @Column(name = "study_year")
    private Integer studyYear;

    private LocalDateTime updatedAt;

    public Curriculum() {}

    public Integer getCurriculumId() { return curriculumId; }
    public void setCurriculumId(Integer curriculumId) { this.curriculumId = curriculumId; }

    public AcademicYear getAcademicYear() { return academicYear; }
    public void setAcademicYear(AcademicYear academicYear) { this.academicYear = academicYear; }

    public Specialty getSpecialty() { return specialty; }
    public void setSpecialty(Specialty specialty) { this.specialty = specialty; }

    public Module getModule() { return module; }
    public void setModule(Module module) { this.module = module; }

    public Integer getSemester() { return semester; }
    public void setSemester(Integer semester) { this.semester = semester; }

    public Integer getStudyYear() { return studyYear; }
    public void setStudyYear(Integer studyYear) { this.studyYear = studyYear; }

    public LocalDateTime getUpdatedAt() { return updatedAt; }
    public void setUpdatedAt(LocalDateTime updatedAt) { this.updatedAt = updatedAt; }
}
