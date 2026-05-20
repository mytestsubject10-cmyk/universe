package com.university.backend.dto.response;

public class TimetableSlotResponse {
    private Integer slotId;
    private Integer moduleId;
    private String moduleName;
    private String sessionType;
    private Integer teacherId;
    private String teacherName;
    private Integer roomId;
    private String roomName;
    private Integer sectionId;
    private String sectionName;
    private Integer groupId;
    private String groupName;
    private String dayOfWeek;
    private String startTime;
    private String endTime;

    private TimetableSlotResponse() {}

    public static Builder builder() { return new Builder(); }

    public static class Builder {
        private final TimetableSlotResponse r = new TimetableSlotResponse();
        public Builder slotId(Integer v) { r.slotId = v; return this; }
        public Builder moduleId(Integer v) { r.moduleId = v; return this; }
        public Builder moduleName(String v) { r.moduleName = v; return this; }
        public Builder sessionType(String v) { r.sessionType = v; return this; }
        public Builder teacherId(Integer v) { r.teacherId = v; return this; }
        public Builder teacherName(String v) { r.teacherName = v; return this; }
        public Builder roomId(Integer v) { r.roomId = v; return this; }
        public Builder roomName(String v) { r.roomName = v; return this; }
        public Builder sectionId(Integer v) { r.sectionId = v; return this; }
        public Builder sectionName(String v) { r.sectionName = v; return this; }
        public Builder groupId(Integer v) { r.groupId = v; return this; }
        public Builder groupName(String v) { r.groupName = v; return this; }
        public Builder dayOfWeek(String v) { r.dayOfWeek = v; return this; }
        public Builder startTime(String v) { r.startTime = v; return this; }
        public Builder endTime(String v) { r.endTime = v; return this; }
        public TimetableSlotResponse build() { return r; }
    }

    public Integer getSlotId() { return slotId; }
    public Integer getModuleId() { return moduleId; }
    public String getModuleName() { return moduleName; }
    public String getSessionType() { return sessionType; }
    public Integer getTeacherId() { return teacherId; }
    public String getTeacherName() { return teacherName; }
    public Integer getRoomId() { return roomId; }
    public String getRoomName() { return roomName; }
    public Integer getSectionId() { return sectionId; }
    public String getSectionName() { return sectionName; }
    public Integer getGroupId() { return groupId; }
    public String getGroupName() { return groupName; }
    public String getDayOfWeek() { return dayOfWeek; }
    public String getStartTime() { return startTime; }
    public String getEndTime() { return endTime; }
}
