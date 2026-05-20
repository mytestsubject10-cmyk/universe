package com.university.backend.dto.response;

import com.fasterxml.jackson.databind.annotation.JsonSerialize;
import com.university.backend.config.SignedUploadUrlSerializer;

public class StudentProfileResponse {
    private Integer userId;
    private String username;
    private String fullName;
    private String email;
    @JsonSerialize(using = SignedUploadUrlSerializer.class)
    private String profileImageUrl;
    private String studentIdNumber;
    private String enrollmentStatus;
    private boolean isDelegate;
    private Integer sectionId;
    private String sectionName;
    private Integer specialtyId;
    private String specialtyName;
    private String groupName;
    private String academicYear;

    private StudentProfileResponse() {}

    public static StudentProfileResponseBuilder builder() { return new StudentProfileResponseBuilder(); }

    public static class StudentProfileResponseBuilder {
        private final StudentProfileResponse r = new StudentProfileResponse();
        public StudentProfileResponseBuilder userId(Integer v)           { r.userId = v; return this; }
        public StudentProfileResponseBuilder username(String v)          { r.username = v; return this; }
        public StudentProfileResponseBuilder fullName(String v)          { r.fullName = v; return this; }
        public StudentProfileResponseBuilder email(String v)             { r.email = v; return this; }
        public StudentProfileResponseBuilder profileImageUrl(String v)   { r.profileImageUrl = v; return this; }
        public StudentProfileResponseBuilder studentIdNumber(String v)   { r.studentIdNumber = v; return this; }
        public StudentProfileResponseBuilder enrollmentStatus(String v)  { r.enrollmentStatus = v; return this; }
        public StudentProfileResponseBuilder isDelegate(boolean v)       { r.isDelegate = v; return this; }
        public StudentProfileResponseBuilder sectionId(Integer v)        { r.sectionId = v; return this; }
        public StudentProfileResponseBuilder sectionName(String v)       { r.sectionName = v; return this; }
        public StudentProfileResponseBuilder specialtyId(Integer v)      { r.specialtyId = v; return this; }
        public StudentProfileResponseBuilder specialtyName(String v)     { r.specialtyName = v; return this; }
        public StudentProfileResponseBuilder groupName(String v)         { r.groupName = v; return this; }
        public StudentProfileResponseBuilder academicYear(String v)      { r.academicYear = v; return this; }
        public StudentProfileResponse build()                            { return r; }
    }

    public Integer getUserId() { return userId; }
    public String getUsername() { return username; }
    public String getFullName() { return fullName; }
    public String getEmail() { return email; }
    public String getProfileImageUrl() { return profileImageUrl; }
    public String getStudentIdNumber() { return studentIdNumber; }
    public String getEnrollmentStatus() { return enrollmentStatus; }
    public boolean isDelegate() { return isDelegate; }
    public Integer getSectionId() { return sectionId; }
    public String getSectionName() { return sectionName; }
    public Integer getSpecialtyId() { return specialtyId; }
    public String getSpecialtyName() { return specialtyName; }
    public String getGroupName() { return groupName; }
    public String getAcademicYear() { return academicYear; }
}
