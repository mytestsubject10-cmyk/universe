package com.university.backend.repository;

import com.university.backend.entity.Enrollment;
import org.springframework.data.jpa.repository.JpaRepository;
import java.util.List;
import java.util.Optional;

public interface EnrollmentRepository extends JpaRepository<Enrollment, Integer> {
    List<Enrollment> findByStudentUserId(Integer studentId);
    List<Enrollment> findByModuleModuleId(Integer moduleId);

    // Added for EnrollmentController
    Optional<Enrollment> findByStudentUserIdAndModuleModuleId(Integer studentId, Integer moduleId);
    boolean existsByStudentUserIdAndModuleModuleId(Integer studentId, Integer moduleId);
}
