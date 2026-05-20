package com.university.backend.repository;

import com.university.backend.entity.Club;
import org.springframework.data.jpa.repository.JpaRepository;
import java.util.List;
import java.util.Optional;

public interface ClubRepository extends JpaRepository<Club, Integer> {

    List<Club> findByDeletedFalse();

    /** Clubs led by a given user. A user may lead multiple clubs. */
    List<Club> findByPresidentUserIdAndDeletedFalse(Integer userId);

    Optional<Club> findByClubIdAndDeletedFalse(Integer clubId);

    boolean existsByNameIgnoreCase(String name);
}
