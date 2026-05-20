package com.university.backend.repository;

import com.university.backend.entity.OfficeHour;
import org.springframework.data.jpa.repository.JpaRepository;
import java.util.List;

public interface OfficeHourRepository extends JpaRepository<OfficeHour, Integer> {

    /**
     * All office-hour slots for one teacher, ordered the way they should be
     * displayed: by day-of-week first (alphabetical here is fine — the front
     * end maps to its own day order), then by start time.
     */
    List<OfficeHour> findByTeacherUserIdOrderByDayOfWeekAscStartTimeAsc(Integer teacherId);
}
