package com.university.backend.dto.response;

public class AdminStatsResponse {
    private long totalStudents;
    private long totalTeachers;
    private long totalModules;
    private long totalSections;
    private long activeUsers;
    private long activeCourses;

    private AdminStatsResponse() {}

    public static Builder builder() { return new Builder(); }

    public static class Builder {
        private final AdminStatsResponse r = new AdminStatsResponse();
        public Builder totalStudents(long v)  { r.totalStudents = v; return this; }
        public Builder totalTeachers(long v)  { r.totalTeachers = v; return this; }
        public Builder totalModules(long v)   { r.totalModules = v; return this; }
        public Builder totalSections(long v)  { r.totalSections = v; return this; }
        public Builder activeUsers(long v)    { r.activeUsers = v; return this; }
        public Builder activeCourses(long v)  { r.activeCourses = v; return this; }
        public AdminStatsResponse build()     { return r; }
    }

    public long getTotalStudents() { return totalStudents; }
    public long getTotalTeachers() { return totalTeachers; }
    public long getTotalModules()  { return totalModules; }
    public long getTotalSections() { return totalSections; }
    public long getActiveUsers()   { return activeUsers; }
    public long getActiveCourses() { return activeCourses; }
}
