package com.university.backend.repository;

import com.university.backend.entity.StudentGroup;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;

public interface StudentGroupRepository extends JpaRepository<StudentGroup, Integer> {
    List<StudentGroup> findByIsDeletedFalse();
    List<StudentGroup> findBySectionSectionId(Integer sectionId);
}
