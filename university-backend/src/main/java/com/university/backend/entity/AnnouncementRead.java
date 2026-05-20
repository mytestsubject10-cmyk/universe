package com.university.backend.entity;

import jakarta.persistence.*;
import java.time.LocalDateTime;

@Entity
@Table(name = "announcement_reads", schema = "uni_sys")
public class AnnouncementRead {

    @Id @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Integer readId;

    @ManyToOne @JoinColumn(name = "announcement_id")
    private Announcement announcement;

    @ManyToOne @JoinColumn(name = "user_id")
    private User user;

    private LocalDateTime readAt;

    public AnnouncementRead() {}

    public Integer getReadId() { return readId; }
    public void setReadId(Integer readId) { this.readId = readId; }

    public Announcement getAnnouncement() { return announcement; }
    public void setAnnouncement(Announcement announcement) { this.announcement = announcement; }

    public User getUser() { return user; }
    public void setUser(User user) { this.user = user; }

    public LocalDateTime getReadAt() { return readAt; }
    public void setReadAt(LocalDateTime readAt) { this.readAt = readAt; }

}
