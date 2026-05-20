package com.university.backend.entity;

import java.io.Serializable;
import java.util.Objects;

/**
 * Composite primary key for ClubMembership = (club_id, student_id).
 * Mirrors the actual PK definition in uni_sys.club_memberships.
 */
public class ClubMembershipId implements Serializable {

    private Integer club;     // matches the @MapsId field name on the entity
    private Integer student;

    @Override
    public boolean equals(Object o) {
        if (this == o) return true;
        if (!(o instanceof ClubMembershipId that)) return false;
        return Objects.equals(club, that.club) && Objects.equals(student, that.student);
    }

    @Override
    public int hashCode() {
        return Objects.hash(club, student);
    }

    public ClubMembershipId() {}

    public Integer getClub() { return club; }
    public void setClub(Integer club) { this.club = club; }

    public Integer getStudent() { return student; }
    public void setStudent(Integer student) { this.student = student; }

}
