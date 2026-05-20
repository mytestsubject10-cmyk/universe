package com.university.backend.repository;

import com.university.backend.entity.ModuleTeacher;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;
import java.util.Optional;

public interface ModuleTeacherRepository extends JpaRepository<ModuleTeacher, Integer> {

    List<ModuleTeacher> findByModuleModuleId(Integer moduleId);

    List<ModuleTeacher> findByTeacherUserId(Integer userId);

    Optional<ModuleTeacher> findByModuleModuleIdAndTeacherUserIdAndSessionType(
            Integer moduleId, Integer teacherId, String sessionType);

    boolean existsByModuleModuleIdAndTeacherUserIdAndSessionType(
            Integer moduleId, Integer teacherId, String sessionType);

    void deleteByModuleModuleIdAndTeacherUserIdAndSessionType(
            Integer moduleId, Integer teacherId, String sessionType);
}