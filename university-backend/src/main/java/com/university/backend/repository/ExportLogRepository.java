package com.university.backend.repository;

import com.university.backend.entity.ExportLog;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;

public interface ExportLogRepository extends JpaRepository<ExportLog, Integer> {

    /**
     * Newest first, page-bounded. Returns a plain List so the service doesn't
     * have to deal with Spring's Page<T> wrapper for a "give me the last 50"
     * read pattern.
     */
    List<ExportLog> findAllByOrderByExportedAtDesc(Pageable pageable);
}
