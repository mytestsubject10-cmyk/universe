package com.university.backend.repository;

import com.university.backend.entity.AnnouncementRead;
import org.springframework.data.jpa.repository.JpaRepository;

public interface AnnouncementReadRepository extends JpaRepository<AnnouncementRead, Integer> {
    boolean existsByAnnouncementAnnouncementIdAndUserUserId(Integer announcementId, Integer userId);
}
