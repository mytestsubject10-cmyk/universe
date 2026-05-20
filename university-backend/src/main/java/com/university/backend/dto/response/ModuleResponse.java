package com.university.backend.dto.response;

public class ModuleResponse {
    private Integer moduleId;
    private String name;
    private String code;
    private String description;
    private Integer credits;
    private Integer sectionId;
    private String sectionName;
    private String specialtyName;
    private Integer studentCount;

    private ModuleResponse() {}

    public static Builder builder() { return new Builder(); }

    public static class Builder {
        private final ModuleResponse r = new ModuleResponse();
        public Builder moduleId(Integer v) { r.moduleId = v; return this; }
        public Builder name(String v) { r.name = v; return this; }
        public Builder code(String v) { r.code = v; return this; }
        public Builder description(String v) { r.description = v; return this; }
        public Builder credits(Integer v) { r.credits = v; return this; }
        public Builder sectionId(Integer v) { r.sectionId = v; return this; }
        public Builder sectionName(String v) { r.sectionName = v; return this; }
        public Builder specialtyName(String v) { r.specialtyName = v; return this; }
        public Builder studentCount(Integer v) { r.studentCount = v; return this; }
        public ModuleResponse build() { return r; }
    }

    public Integer getModuleId() { return moduleId; }
    public String getName() { return name; }
    public String getCode() { return code; }
    public String getDescription() { return description; }
    public Integer getCredits() { return credits; }
    public Integer getSectionId() { return sectionId; }
    public String getSectionName() { return sectionName; }
    public String getSpecialtyName() { return specialtyName; }
    public Integer getStudentCount() { return studentCount; }
}