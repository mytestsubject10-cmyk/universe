package com.university.backend.enums;

public enum UserRole {
    ADMIN,      // moderates students/teachers via the app
    TEACHER,    // enters grades, manages sessions, uploads resources
    STUDENT,    // views own grades, timetable, submits assignments
    DEVELOPER   // read-only access to audit logs and system health
}
