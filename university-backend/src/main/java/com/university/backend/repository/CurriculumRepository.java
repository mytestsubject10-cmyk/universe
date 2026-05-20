package com.university.backend.repository;

import com.university.backend.entity.Curriculum;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;

public interface CurriculumRepository extends JpaRepository<Curriculum, Integer> {
    List<Curriculum> findByModuleModuleId(Integer moduleId);
    List<Curriculum> findBySpecialtySpecialtyId(Integer specialtyId);
    List<Curriculum> findByModuleModuleIdAndSpecialtySpecialtyId(Integer moduleId, Integer specialtyId);
    boolean existsByModuleModuleIdAndSpecialtySpecialtyIdAndAcademicYearYearIdAndSemester(
            Integer moduleId, Integer specialtyId, Integer yearId, Integer semester);
}
