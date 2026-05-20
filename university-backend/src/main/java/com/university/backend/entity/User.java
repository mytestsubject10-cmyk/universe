package com.university.backend.entity;

import com.university.backend.enums.UserRole;
import jakarta.persistence.*;
import java.time.LocalDateTime;
import org.hibernate.annotations.JdbcType;
import org.hibernate.dialect.PostgreSQLEnumJdbcType;

@Entity
@Table(name = "users", schema = "uni_sys")
public class User {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    @Column(name = "user_id")
    private Integer userId;

    @Column(name = "username", unique = true, nullable = false, length = 50)
    private String username;

    @Column(name = "full_name", nullable = false, length = 100)
    private String fullName;

    @Column(name = "email", unique = true, nullable = false, length = 120)
    private String email;

    @Column(name = "password_hash", nullable = false)
    private String passwordHash;

    @Enumerated(EnumType.STRING)
    @JdbcType(PostgreSQLEnumJdbcType.class)
    @Column(name = "role", nullable = false, columnDefinition = "uni_sys.user_role_enum")
    private UserRole role;

    @Column(name = "profile_picture_url")
    private String profileImageUrl;

    @Column(name = "is_active", nullable = false)
    private boolean active = true;

    @Column(name = "is_deleted", nullable = false)
    private boolean deleted = false;

    @Column(name = "deleted_at")
    private LocalDateTime deletedAt;

    @Column(name = "deleted_by")
    private Integer deletedBy;

    @Column(name = "last_login")
    private LocalDateTime lastLoginAt;

    @Column(name = "created_at")
    private LocalDateTime createdAt;

    @Column(name = "updated_at")
    private LocalDateTime updatedAt;

    public User() {}

    // Builder support
    public static Builder builder() { return new Builder(); }

    public static class Builder {
        private final User u = new User();
        public Builder userId(Integer v)         { u.userId = v; return this; }
        public Builder username(String v)        { u.username = v; return this; }
        public Builder fullName(String v)        { u.fullName = v; return this; }
        public Builder email(String v)           { u.email = v; return this; }
        public Builder passwordHash(String v)    { u.passwordHash = v; return this; }
        public Builder role(UserRole v)          { u.role = v; return this; }
        public Builder profileImageUrl(String v) { u.profileImageUrl = v; return this; }
        public Builder active(boolean v)         { u.active = v; return this; }
        public Builder deleted(boolean v)        { u.deleted = v; return this; }
        public Builder deletedAt(LocalDateTime v){ u.deletedAt = v; return this; }
        public Builder deletedBy(Integer v)      { u.deletedBy = v; return this; }
        public Builder lastLoginAt(LocalDateTime v){ u.lastLoginAt = v; return this; }
        public Builder createdAt(LocalDateTime v){ u.createdAt = v; return this; }
        public Builder updatedAt(LocalDateTime v){ u.updatedAt = v; return this; }
        public User build() { return u; }
    }

    public Integer getUserId() { return userId; }
    public void setUserId(Integer userId) { this.userId = userId; }

    public String getUsername() { return username; }
    public void setUsername(String username) { this.username = username; }

    public String getFullName() { return fullName; }
    public void setFullName(String fullName) { this.fullName = fullName; }

    public String getEmail() { return email; }
    public void setEmail(String email) { this.email = email; }

    public String getPasswordHash() { return passwordHash; }
    public void setPasswordHash(String passwordHash) { this.passwordHash = passwordHash; }

    public UserRole getRole() { return role; }
    public void setRole(UserRole role) { this.role = role; }

    public String getProfileImageUrl() { return profileImageUrl; }
    public void setProfileImageUrl(String profileImageUrl) { this.profileImageUrl = profileImageUrl; }

    public boolean isActive() { return active; }
    public void setActive(boolean active) { this.active = active; }

    public boolean isDeleted() { return deleted; }
    public void setDeleted(boolean deleted) { this.deleted = deleted; }

    public LocalDateTime getDeletedAt() { return deletedAt; }
    public void setDeletedAt(LocalDateTime deletedAt) { this.deletedAt = deletedAt; }

    public Integer getDeletedBy() { return deletedBy; }
    public void setDeletedBy(Integer deletedBy) { this.deletedBy = deletedBy; }

    public LocalDateTime getLastLoginAt() { return lastLoginAt; }
    public void setLastLoginAt(LocalDateTime lastLoginAt) { this.lastLoginAt = lastLoginAt; }

    public LocalDateTime getCreatedAt() { return createdAt; }
    public void setCreatedAt(LocalDateTime createdAt) { this.createdAt = createdAt; }

    public LocalDateTime getUpdatedAt() { return updatedAt; }
    public void setUpdatedAt(LocalDateTime updatedAt) { this.updatedAt = updatedAt; }
}
