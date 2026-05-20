package com.university.backend.repository;

import com.university.backend.entity.Section;
import org.springframework.data.jpa.repository.JpaRepository;
import java.util.List;

public interface SectionRepository extends JpaRepository<Section, Integer> {
    List<Section> findBySpecialtySpecialtyId(Integer specialtyId);
    List<Section> findByYearYearId(Integer yearId);
    List<Section> findByIsDeletedFalse();
}
