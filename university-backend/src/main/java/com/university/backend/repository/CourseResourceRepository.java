package com.university.backend.repository;

import com.university.backend.entity.CourseResource;
import org.springframework.data.jpa.repository.JpaRepository;
import java.util.List;

public interface CourseResourceRepository extends JpaRepository<CourseResource, Integer> {
    List<CourseResource> findByModuleModuleId(Integer moduleId);
    List<CourseResource> findByTeacherUserId(Integer teacherId);
    // Ordered version used by ResourceController
    List<CourseResource> findByModuleModuleIdOrderByChapterNumberAscResourceOrderAsc(Integer moduleId);

    /** Used by FileAccessAuthorizer to identify the resource that owns a file. */
    java.util.Optional<CourseResource> findByFileUrl(String fileUrl);
}
