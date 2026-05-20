package com.university.backend.entity;

import jakarta.persistence.*;
import java.time.LocalDateTime;

@Entity
@Table(name = "reunion_attendees", schema = "uni_sys")
public class ReunionAttendee {

    @Id @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Integer attendeeId;

    @ManyToOne @JoinColumn(name = "reunion_id")
    private Reunion reunion;

    @ManyToOne @JoinColumn(name = "user_id")
    private User user;

    private boolean attended = false;
    private LocalDateTime confirmedAt;

    public ReunionAttendee() {}

    public Integer getAttendeeId() { return attendeeId; }
    public void setAttendeeId(Integer attendeeId) { this.attendeeId = attendeeId; }

    public Reunion getReunion() { return reunion; }
    public void setReunion(Reunion reunion) { this.reunion = reunion; }

    public User getUser() { return user; }
    public void setUser(User user) { this.user = user; }

    public boolean isAttended() { return attended; }
    public void setAttended(boolean attended) { this.attended = attended; }

    public LocalDateTime getConfirmedAt() { return confirmedAt; }
    public void setConfirmedAt(LocalDateTime confirmedAt) { this.confirmedAt = confirmedAt; }

}
