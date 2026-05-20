package com.university.backend.repository;

import com.university.backend.entity.TeacherProfile;
import org.springframework.data.jpa.repository.JpaRepository;
import java.util.Optional;

public interface TeacherProfileRepository extends JpaRepository<TeacherProfile, Integer> {
    Optional<TeacherProfile> findByUserUserId(Integer userId);
}
