package com.university.backend.entity;

import com.university.backend.enums.AcademicRank;
import jakarta.persistence.*;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;
import java.time.LocalDateTime;

@Entity
@Table(name = "teacher_profiles", schema = "uni_sys")
public class TeacherProfile {

    @Id
    private Integer userId;

    @OneToOne
    @MapsId
    @JoinColumn(name = "user_id")
    private User user;

    @Column(length = 150)
    private String department;

    @Column(columnDefinition = "text")
    private String researchArea;

    @Column(length = 100)
    private String officeLocation;

    @Column(length = 20)
    private String officeNumber;

    private String personalWebsite;

    @Column(columnDefinition = "text")
    private String bioExtended;

    @Enumerated(EnumType.STRING)
    @JdbcTypeCode(SqlTypes.NAMED_ENUM)
    private AcademicRank academicRank = AcademicRank.PERMANENT;

    private boolean isDeleted = false;
    private LocalDateTime deletedAt;
    private Integer deletedBy;
    private LocalDateTime createdAt;
    private LocalDateTime updatedAt;

    public TeacherProfile() {}

    public Integer getUserId() { return userId; }
    public void setUserId(Integer userId) { this.userId = userId; }

    public User getUser() { return user; }
    public void setUser(User user) { this.user = user; }

    public String getDepartment() { return department; }
    public void setDepartment(String department) { this.department = department; }

    public String getResearchArea() { return researchArea; }
    public void setResearchArea(String researchArea) { this.researchArea = researchArea; }

    public String getOfficeLocation() { return officeLocation; }
    public void setOfficeLocation(String officeLocation) { this.officeLocation = officeLocation; }

    public String getOfficeNumber() { return officeNumber; }
    public void setOfficeNumber(String officeNumber) { this.officeNumber = officeNumber; }

    public String getPersonalWebsite() { return personalWebsite; }
    public void setPersonalWebsite(String personalWebsite) { this.personalWebsite = personalWebsite; }

    public String getBioExtended() { return bioExtended; }
    public void setBioExtended(String bioExtended) { this.bioExtended = bioExtended; }

    public AcademicRank getAcademicRank() { return academicRank; }
    public void setAcademicRank(AcademicRank academicRank) { this.academicRank = academicRank; }

    public boolean isDeleted() { return isDeleted; }
    public void setDeleted(boolean deleted) { isDeleted = deleted; }

    public LocalDateTime getDeletedAt() { return deletedAt; }
    public void setDeletedAt(LocalDateTime deletedAt) { this.deletedAt = deletedAt; }

    public Integer getDeletedBy() { return deletedBy; }
    public void setDeletedBy(Integer deletedBy) { this.deletedBy = deletedBy; }

    public LocalDateTime getCreatedAt() { return createdAt; }
    public void setCreatedAt(LocalDateTime createdAt) { this.createdAt = createdAt; }

    public LocalDateTime getUpdatedAt() { return updatedAt; }
    public void setUpdatedAt(LocalDateTime updatedAt) { this.updatedAt = updatedAt; }
}
