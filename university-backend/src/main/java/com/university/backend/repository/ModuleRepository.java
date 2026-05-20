package com.university.backend.repository;

import com.university.backend.entity.Module;
import org.springframework.data.jpa.repository.JpaRepository;
import java.util.List;

public interface ModuleRepository extends JpaRepository<Module, Integer> {
    List<Module> findByIsDeletedFalse();
}
