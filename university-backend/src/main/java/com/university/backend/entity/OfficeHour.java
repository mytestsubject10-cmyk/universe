package com.university.backend.entity;

import jakarta.persistence.*;
import java.time.LocalTime;
import java.time.LocalDateTime;

/**
 * Teacher office-hour slot. Stored in uni_sys.office_hours.
 *
 * NOTE on column names: the DB primary key is `slot_id`, NOT
 * `office_hour_id`. Without the explicit @Column mapping, Hibernate's
 * snake_case naming strategy would derive `office_hour_id` and every
 * query would explode at runtime ("column office_hour_id does not exist").
 * Likewise `location` is varchar(50) in the DB, so length is pinned to
 * match — Hibernate's schema-validation mode will fail-fast otherwise.
 */
@Entity
@Table(name = "office_hours", schema = "uni_sys")
public class OfficeHour {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    @Column(name = "slot_id")
    private Integer officeHourId;

    @ManyToOne
    @JoinColumn(name = "teacher_id")
    private User teacher;

    @Column(name = "day_of_week", length = 15)
    private String dayOfWeek;

    @Column(name = "start_time", nullable = false)
    private LocalTime startTime;

    @Column(name = "end_time", nullable = false)
    private LocalTime endTime;

    @Column(name = "location", length = 50)
    private String location;

    @Column(name = "created_at")
    private LocalDateTime createdAt;

    @Column(name = "updated_at")
    private LocalDateTime updatedAt;

    public OfficeHour() {}

    public Integer getOfficeHourId() { return officeHourId; }
    public void setOfficeHourId(Integer officeHourId) { this.officeHourId = officeHourId; }

    public User getTeacher() { return teacher; }
    public void setTeacher(User teacher) { this.teacher = teacher; }

    public String getDayOfWeek() { return dayOfWeek; }
    public void setDayOfWeek(String dayOfWeek) { this.dayOfWeek = dayOfWeek; }

    public LocalTime getStartTime() { return startTime; }
    public void setStartTime(LocalTime startTime) { this.startTime = startTime; }

    public LocalTime getEndTime() { return endTime; }
    public void setEndTime(LocalTime endTime) { this.endTime = endTime; }

    public String getLocation() { return location; }
    public void setLocation(String location) { this.location = location; }

    public LocalDateTime getCreatedAt() { return createdAt; }
    public void setCreatedAt(LocalDateTime createdAt) { this.createdAt = createdAt; }

    public LocalDateTime getUpdatedAt() { return updatedAt; }
    public void setUpdatedAt(LocalDateTime updatedAt) { this.updatedAt = updatedAt; }

}
