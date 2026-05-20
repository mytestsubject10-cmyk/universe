package com.university.backend.repository;

import com.university.backend.entity.Reunion;
import org.springframework.data.jpa.repository.JpaRepository;
import java.util.List;

public interface ReunionRepository extends JpaRepository<Reunion, Integer> {
    List<Reunion> findByOrganizerUserId(Integer organizerId);
}
