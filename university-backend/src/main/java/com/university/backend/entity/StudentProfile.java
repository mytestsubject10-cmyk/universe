package com.university.backend.entity;

import jakarta.persistence.*;

@Entity
@Table(name = "student_profiles", schema = "uni_sys")
public class StudentProfile {

    @Id
    @Column(name = "user_id")
    private Integer userId;

    @OneToOne(fetch = FetchType.LAZY)
    @MapsId
    @JoinColumn(name = "user_id")
    private User user;

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "section_id")
    private Section section;

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "group_id")
    private StudentGroup group;

    @Column(name = "student_id_number", unique = true, length = 20)
    private String studentIdNumber;

    @Column(name = "enrollment_status", length = 20)
    private String enrollmentStatus = "ACTIVE";

    @Column(name = "is_delegate", nullable = false)
    private boolean delegate = false;

    public StudentProfile() {}

    public Integer getUserId() { return userId; }
    public void setUserId(Integer userId) { this.userId = userId; }

    public User getUser() { return user; }
    public void setUser(User user) { this.user = user; }

    public Section getSection() { return section; }
    public void setSection(Section section) { this.section = section; }

    public StudentGroup getGroup() { return group; }
    public void setGroup(StudentGroup group) { this.group = group; }

    public String getStudentIdNumber() { return studentIdNumber; }
    public void setStudentIdNumber(String studentIdNumber) { this.studentIdNumber = studentIdNumber; }

    public String getEnrollmentStatus() { return enrollmentStatus; }
    public void setEnrollmentStatus(String enrollmentStatus) { this.enrollmentStatus = enrollmentStatus; }

    public boolean isDelegate() { return delegate; }
    public void setDelegate(boolean delegate) { this.delegate = delegate; }
}
