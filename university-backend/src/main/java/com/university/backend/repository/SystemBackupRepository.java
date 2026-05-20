package com.university.backend.repository;

import com.university.backend.entity.SystemBackup;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;

public interface SystemBackupRepository extends JpaRepository<SystemBackup, Integer> {

    /**
     * Newest first. The dashboard shows the most recent six; the full history
     * page shows up to 50. Both fit comfortably in memory.
     */
    List<SystemBackup> findTop50ByOrderByBackupDateDesc();
}
