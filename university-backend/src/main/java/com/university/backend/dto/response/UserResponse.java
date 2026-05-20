package com.university.backend.dto.response;

import com.fasterxml.jackson.annotation.JsonProperty;
import com.fasterxml.jackson.databind.annotation.JsonSerialize;
import com.university.backend.config.SignedUploadUrlSerializer;
import java.time.LocalDateTime;

public class UserResponse {
    private Integer userId;
    private String username;
    private String fullName;
    private String email;
    private String role;
    @JsonProperty("is_active")
    private boolean isActive;
    @JsonSerialize(using = SignedUploadUrlSerializer.class)
    private String profileImageUrl;
    private LocalDateTime lastLoginAt;
    private LocalDateTime createdAt;

    // ── Student profile fields (null for non-students) ──────────────
    @JsonProperty("student_id_number")
    private String studentIdNumber;
    @JsonProperty("section_id")
    private Integer sectionId;
    @JsonProperty("section_name")
    private String sectionName;
    @JsonProperty("specialty_name")
    private String specialtyName;
    @JsonProperty("study_year")
    private Integer studyYear;
    @JsonProperty("group_id")
    private Integer groupId;
    @JsonProperty("group_number")
    private Integer groupNumber;
    @JsonProperty("enrollment_status")
    private String enrollmentStatus;
    @JsonProperty("is_delegate")
    private Boolean isDelegate;

    private UserResponse() {}

    public static Builder builder() { return new Builder(); }

    public static class Builder {
        private final UserResponse r = new UserResponse();
        public Builder userId(Integer v)              { r.userId = v; return this; }
        public Builder username(String v)             { r.username = v; return this; }
        public Builder fullName(String v)             { r.fullName = v; return this; }
        public Builder email(String v)                { r.email = v; return this; }
        public Builder role(String v)                 { r.role = v; return this; }
        public Builder isActive(boolean v)            { r.isActive = v; return this; }
        public Builder profileImageUrl(String v)      { r.profileImageUrl = v; return this; }
        public Builder lastLoginAt(LocalDateTime v)   { r.lastLoginAt = v; return this; }
        public Builder createdAt(LocalDateTime v)     { r.createdAt = v; return this; }
        public Builder studentIdNumber(String v)      { r.studentIdNumber = v; return this; }
        public Builder sectionId(Integer v)           { r.sectionId = v; return this; }
        public Builder sectionName(String v)          { r.sectionName = v; return this; }
        public Builder specialtyName(String v)        { r.specialtyName = v; return this; }
        public Builder studyYear(Integer v)           { r.studyYear = v; return this; }
        public Builder groupId(Integer v)             { r.groupId = v; return this; }
        public Builder groupNumber(Integer v)         { r.groupNumber = v; return this; }
        public Builder enrollmentStatus(String v)     { r.enrollmentStatus = v; return this; }
        public Builder isDelegate(Boolean v)          { r.isDelegate = v; return this; }
        public UserResponse build()                   { return r; }
    }

    public Integer getUserId() { return userId; }
    public String getUsername() { return username; }
    public String getFullName() { return fullName; }
    public String getEmail() { return email; }
    public String getRole() { return role; }
    public boolean isActive() { return isActive; }
    public String getProfileImageUrl() { return profileImageUrl; }
    public LocalDateTime getLastLoginAt() { return lastLoginAt; }
    public LocalDateTime getCreatedAt() { return createdAt; }
    public String getStudentIdNumber() { return studentIdNumber; }
    public Integer getSectionId() { return sectionId; }
    public String getSectionName() { return sectionName; }
    public String getSpecialtyName() { return specialtyName; }
    public Integer getStudyYear() { return studyYear; }
    public Integer getGroupId() { return groupId; }
    public Integer getGroupNumber() { return groupNumber; }
    public String getEnrollmentStatus() { return enrollmentStatus; }
    public Boolean getIsDelegate() { return isDelegate; }
}
