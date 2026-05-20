package com.university.backend.dto.request;

import com.fasterxml.jackson.annotation.JsonProperty;
import jakarta.validation.constraints.NotBlank;

/**
 * NOTE: The application has `spring.jackson.property-naming-strategy=SNAKE_CASE`
 * configured globally in application.properties. Without the @JsonProperty
 * annotations below, Jackson would expect the request body to use the keys
 * `pending_token` and `student_id_number`, but the frontend (login.html /
 * api.js) sends camelCase: `pendingToken` and `studentIdNumber`. As a result
 * both fields would deserialize as null and the @NotBlank validation would
 * fail with "pendingToken is required" / "studentIdNumber is required".
 *
 * Pinning the JSON names here keeps this DTO immune to the global strategy.
 */
public class VerifyStudentIdRequest {

    @NotBlank(message = "pendingToken is required")
    @JsonProperty("pendingToken")
    private String pendingToken;

    @NotBlank(message = "studentIdNumber is required")
    @JsonProperty("studentIdNumber")
    private String studentIdNumber;

    public VerifyStudentIdRequest() {}

    public String getPendingToken() { return pendingToken; }
    public void setPendingToken(String pendingToken) { this.pendingToken = pendingToken; }

    public String getStudentIdNumber() { return studentIdNumber; }
    public void setStudentIdNumber(String studentIdNumber) { this.studentIdNumber = studentIdNumber; }

}
