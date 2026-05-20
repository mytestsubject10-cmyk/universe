package com.university.backend.entity;

import jakarta.persistence.*;
import java.time.LocalDateTime;

@Entity
@Table(name = "academic_years", schema = "uni_sys")
public class AcademicYear {

    @Id @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Integer yearId;

    @Column(length = 10)
    private String label;

    private LocalDateTime updatedAt;

    public AcademicYear() {}

    public Integer getYearId() { return yearId; }
    public void setYearId(Integer yearId) { this.yearId = yearId; }

    public String getLabel() { return label; }
    public void setLabel(String label) { this.label = label; }

    public LocalDateTime getUpdatedAt() { return updatedAt; }
    public void setUpdatedAt(LocalDateTime updatedAt) { this.updatedAt = updatedAt; }
}
