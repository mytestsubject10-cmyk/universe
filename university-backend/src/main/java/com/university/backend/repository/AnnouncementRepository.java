package com.university.backend.repository;

import com.university.backend.entity.Announcement;
import org.springframework.data.jpa.repository.JpaRepository;
import java.util.Collection;
import java.util.List;

public interface AnnouncementRepository extends JpaRepository<Announcement, Integer> {
    List<Announcement> findByIsBroadcastTrue();
    List<Announcement> findByTargetGroupId(Integer groupId);
    List<Announcement> findByTargetSectionId(Integer sectionId);
    List<Announcement> findByTargetSpecialtyId(Integer specialtyId);
    List<Announcement> findByTargetClubIdIn(Collection<Integer> clubIds);
    List<Announcement> findByTargetClubIdNotNull();
    List<Announcement> findByIsPinnedTrue();
}
