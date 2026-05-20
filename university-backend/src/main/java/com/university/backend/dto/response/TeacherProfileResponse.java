package com.university.backend.dto.response;

public class TeacherProfileResponse {
    private Integer userId;
    private String username;
    private String fullName;
    private String email;
    private String department;
    private String academicRank;
    private String officeLocation;
    private String officeNumber;
    private String researchArea;
    private String bioExtended;
    private String personalWebsite;

    private TeacherProfileResponse() {}

    public static Builder builder() { return new Builder(); }

    public static class Builder {
        private final TeacherProfileResponse r = new TeacherProfileResponse();
        public Builder userId(Integer v) { r.userId = v; return this; }
        public Builder username(String v) { r.username = v; return this; }
        public Builder fullName(String v) { r.fullName = v; return this; }
        public Builder email(String v) { r.email = v; return this; }
        public Builder department(String v) { r.department = v; return this; }
        public Builder academicRank(String v) { r.academicRank = v; return this; }
        public Builder officeLocation(String v) { r.officeLocation = v; return this; }
        public Builder officeNumber(String v) { r.officeNumber = v; return this; }
        public Builder researchArea(String v) { r.researchArea = v; return this; }
        public Builder bioExtended(String v) { r.bioExtended = v; return this; }
        public Builder personalWebsite(String v) { r.personalWebsite = v; return this; }
        public TeacherProfileResponse build() { return r; }
    }

    public Integer getUserId() { return userId; }
    public String getUsername() { return username; }
    public String getFullName() { return fullName; }
    public String getEmail() { return email; }
    public String getDepartment() { return department; }
    public String getAcademicRank() { return academicRank; }
    public String getOfficeLocation() { return officeLocation; }
    public String getOfficeNumber() { return officeNumber; }
    public String getResearchArea() { return researchArea; }
    public String getBioExtended() { return bioExtended; }
    public String getPersonalWebsite() { return personalWebsite; }
}
