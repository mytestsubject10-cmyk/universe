package com.university.backend.repository;

import com.university.backend.entity.User;
import com.university.backend.enums.UserRole;
import org.springframework.data.jpa.repository.JpaRepository;
import java.util.List;
import java.util.Optional;

public interface UserRepository extends JpaRepository<User, Integer> {
    Optional<User> findByEmail(String email);
    Optional<User> findByUsername(String username);        // needed for username-based login
    boolean existsByEmail(String email);
    boolean existsByUsername(String username);
    List<User> findByRole(UserRole role);
    List<User> findByDeletedFalse();

    /** Used by FileAccessAuthorizer to find which user an avatar belongs to. */
    Optional<User> findByProfileImageUrl(String profileImageUrl);

    /** Count only non-deleted, active users — used by the developer health endpoint. */
    long countByDeletedFalseAndActiveTrue();
}