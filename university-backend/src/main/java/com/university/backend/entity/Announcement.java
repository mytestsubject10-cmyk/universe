package com.university.backend.entity;

import com.university.backend.enums.VisibilityLevel;
import jakarta.persistence.*;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;

import java.time.LocalDateTime;

@Entity
@Table(name = "announcements", schema = "uni_sys")
public class Announcement {

    @Id @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Integer announcementId;

    @ManyToOne @JoinColumn(name = "sender_id")
    private User sender;

    @Column(nullable = false, length = 100)
    private String title;

    @Column(nullable = false, columnDefinition = "text")
    private String message;

    private Integer targetGroupId;
    private Integer targetSectionId;
    private Integer targetSpecialtyId;

    /**
     * Targets a specific club. When set, the announcement is visible to:
     *   - every member of that club (via club_memberships)
     *   - the club leader (clubs.president_id)
     *   - every TEACHER and ADMIN
     *
     * Mutually exclusive with the other target_* columns and is_broadcast,
     * enforced by chk_announcement_single_target. See migration
     * V_001__clubs_announcements.sql.
     */
    private Integer targetClubId;

    @Column(name = "is_broadcast", nullable = false)
    private boolean isBroadcast = false;

    @Column(name = "is_pinned", nullable = false)
    private boolean isPinned = false;

    /**
     * The DB column `visibility_level` is a real PostgreSQL ENUM type
     * (uni_sys.visibility_level_enum), NOT varchar.
     *
     * Plain @Enumerated(EnumType.STRING) makes Hibernate bind the parameter as
     * a VARCHAR / character varying, and Postgres rejects it with:
     *
     *   ERROR: column "visibility_level" is of type uni_sys.visibility_level_enum
     *          but expression is of type character varying
     *
     * The fix is @JdbcTypeCode(SqlTypes.NAMED_ENUM): it tells Hibernate to use
     * PostgreSQLEnumJdbcType, which sends the value as the proper named-enum
     * type. (Hibernate 6.4 / Spring Boot 3.2+.)
     */
    @Enumerated(EnumType.STRING)
    @JdbcTypeCode(SqlTypes.NAMED_ENUM)
    @Column(name = "visibility_level", nullable = false)
    private VisibilityLevel visibilityLevel = VisibilityLevel.PUBLIC;

    private LocalDateTime createdAt;
    private LocalDateTime updatedAt;

    public Announcement() {}

    public Integer getAnnouncementId() { return announcementId; }
    public void setAnnouncementId(Integer announcementId) { this.announcementId = announcementId; }

    public User getSender() { return sender; }
    public void setSender(User sender) { this.sender = sender; }

    public String getTitle() { return title; }
    public void setTitle(String title) { this.title = title; }

    public String getMessage() { return message; }
    public void setMessage(String message) { this.message = message; }

    public Integer getTargetGroupId() { return targetGroupId; }
    public void setTargetGroupId(Integer targetGroupId) { this.targetGroupId = targetGroupId; }

    public Integer getTargetSectionId() { return targetSectionId; }
    public void setTargetSectionId(Integer targetSectionId) { this.targetSectionId = targetSectionId; }

    public Integer getTargetSpecialtyId() { return targetSpecialtyId; }
    public void setTargetSpecialtyId(Integer targetSpecialtyId) { this.targetSpecialtyId = targetSpecialtyId; }

    public Integer getTargetClubId() { return targetClubId; }
    public void setTargetClubId(Integer targetClubId) { this.targetClubId = targetClubId; }

    public boolean isBroadcast() { return isBroadcast; }
    public void setBroadcast(boolean broadcast) { this.isBroadcast = broadcast; }

    public boolean isPinned() { return isPinned; }
    public void setPinned(boolean pinned) { this.isPinned = pinned; }

    public VisibilityLevel getVisibilityLevel() { return visibilityLevel; }
    public void setVisibilityLevel(VisibilityLevel visibilityLevel) { this.visibilityLevel = visibilityLevel; }

    public LocalDateTime getCreatedAt() { return createdAt; }
    public void setCreatedAt(LocalDateTime createdAt) { this.createdAt = createdAt; }

    public LocalDateTime getUpdatedAt() { return updatedAt; }
    public void setUpdatedAt(LocalDateTime updatedAt) { this.updatedAt = updatedAt; }

}
