package com.university.backend.repository;

import com.university.backend.entity.StudentProfile;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;
import java.util.Optional;

public interface StudentProfileRepository extends JpaRepository<StudentProfile, Integer> {
    Optional<StudentProfile> findByUserUserId(Integer userId);
    Optional<StudentProfile> findByStudentIdNumber(String studentIdNumber);

    /** Students that belong to a given group — used by the attendance finalizer. */
    List<StudentProfile> findByGroupGroupId(Integer groupId);

    /** Students in a given section — used by announcement fan-out. */
    List<StudentProfile> findBySectionSectionId(Integer sectionId);

    /** Students whose section is in a specific specialty — used by announcement fan-out. */
    List<StudentProfile> findBySectionSpecialtySpecialtyId(Integer specialtyId);

    /** All class delegates — used by the STAFF_AND_DELEGATES announcement audience. */
    List<StudentProfile> findByDelegateTrue();
}
