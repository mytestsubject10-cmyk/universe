package com.university.backend.repository;

import com.university.backend.entity.ClubMembership;
import com.university.backend.entity.ClubMembershipId;
import org.springframework.data.jpa.repository.JpaRepository;
import java.util.List;
import java.util.Optional;

public interface ClubMembershipRepository
        extends JpaRepository<ClubMembership, ClubMembershipId> {

    /** All members of a given club (excludes the leader unless they also joined as a member). */
    List<ClubMembership> findByClubClubId(Integer clubId);

    /** Every club the given student is a member of. */
    List<ClubMembership> findByStudentUserId(Integer studentUserId);

    Optional<ClubMembership> findByClubClubIdAndStudentUserId(Integer clubId, Integer studentUserId);

    boolean existsByClubClubIdAndStudentUserId(Integer clubId, Integer studentUserId);

    long countByClubClubId(Integer clubId);

    void deleteByClubClubIdAndStudentUserId(Integer clubId, Integer studentUserId);
}
