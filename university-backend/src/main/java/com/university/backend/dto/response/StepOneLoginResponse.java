package com.university.backend.dto.response;


/**
 * Returned for STUDENT logins during step 1 (credentials verified, student-card ID still needed).
 * The pendingToken is a short-lived JWT (5 min) that is ONLY accepted by /api/auth/verify-student-id.
 */
public class StepOneLoginResponse {
    private final boolean requiresStudentId = true;
    private String pendingToken;
    private String fullName;
    private String email;

    public StepOneLoginResponse() {}

    public boolean isRequiresStudentId() { return requiresStudentId; }

    public String getPendingToken() { return pendingToken; }
    public void setPendingToken(String pendingToken) { this.pendingToken = pendingToken; }

    public String getFullName() { return fullName; }
    public void setFullName(String fullName) { this.fullName = fullName; }

    public String getEmail() { return email; }
    public void setEmail(String email) { this.email = email; }

}
