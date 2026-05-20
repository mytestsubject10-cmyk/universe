package com.university.backend.entity;

import jakarta.persistence.*;
import java.time.LocalDate;
import java.time.LocalDateTime;

@Entity
@Table(name = "club_memberships", schema = "uni_sys")
@IdClass(ClubMembershipId.class)
public class ClubMembership {

    @Id @ManyToOne(fetch = FetchType.LAZY) @JoinColumn(name = "club_id")
    private Club club;

    @Id @ManyToOne(fetch = FetchType.LAZY) @JoinColumn(name = "student_id")
    private User student;

    @Column(length = 50)
    private String role = "MEMBER";

    @Column(name = "joined_at")
    private LocalDate joinedAt;

    @Column(name = "updated_at")
    private LocalDateTime updatedAt;

    public ClubMembership() {}

    public static Builder builder() { return new Builder(); }
    public static class Builder {
        private final ClubMembership r = new ClubMembership();
        public Builder club(Club v)           { r.club = v; return this; }
        public Builder student(User v)        { r.student = v; return this; }
        public Builder role(String v)         { r.role = v; return this; }
        public Builder joinedAt(LocalDate v)  { r.joinedAt = v; return this; }
        public Builder updatedAt(LocalDateTime v){ r.updatedAt = v; return this; }
        public ClubMembership build()         { return r; }
    }

    public Club getClub() { return club; }
    public void setClub(Club club) { this.club = club; }
    public User getStudent() { return student; }
    public void setStudent(User student) { this.student = student; }
    public String getRole() { return role; }
    public void setRole(String role) { this.role = role; }
    public LocalDate getJoinedAt() { return joinedAt; }
    public void setJoinedAt(LocalDate joinedAt) { this.joinedAt = joinedAt; }
    public LocalDateTime getUpdatedAt() { return updatedAt; }
    public void setUpdatedAt(LocalDateTime updatedAt) { this.updatedAt = updatedAt; }
}
