package com.university.backend.repository;

import com.university.backend.entity.PasswordReset;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.time.LocalDateTime;
import java.util.Optional;

public interface PasswordResetRepository extends JpaRepository<PasswordReset, Integer> {

    Optional<PasswordReset> findByTokenAndUsedFalse(String token);

    /**
     * Count of reset rows created for one user since {@code since}. Drives
     * the per-hour rate limit.
     *
     * Replaces the old in-memory approach (findAll().stream() over the entire
     * password_resets table, then filter) which scaled badly: every reset
     * attempt did a full table scan, and the table grows monotonically as
     * tokens are never deleted from prior semesters. With (user_id, created_at)
     * pushed to the database, this is now a single indexed COUNT.
     */
    @Query("""
        SELECT COUNT(r) FROM PasswordReset r
        WHERE r.user.userId = :userId
          AND r.createdAt >= :since
        """)
    long countRecentByUser(@Param("userId") Integer userId,
                           @Param("since")  LocalDateTime since);

    /**
     * Drop reset rows that are both expired AND used, OR simply older than
     * the cutoff. Used as a lazy housekeeper called from
     * AuthService.requestPasswordReset() so the table can't grow forever.
     *
     * We don't delete merely-expired rows that are still unused, because a
     * user might want to know "your link expired" (even if we can't honour
     * it) and seeing the row helps debugging if a support ticket lands.
     */
    @Modifying
    @Query("""
        DELETE FROM PasswordReset r
        WHERE (r.used = true AND r.createdAt < :cutoff)
           OR  r.createdAt < :hardCutoff
        """)
    int deleteOldRows(@Param("cutoff")     LocalDateTime cutoff,
                      @Param("hardCutoff") LocalDateTime hardCutoff);
}
