package com.university.backend.entity;

import jakarta.persistence.*;
import java.time.LocalDateTime;

/**
 * Maps to uni_sys.clubs. The president_id column is the SINGLE source of
 * truth for who leads a club ("club leader" tag). Regular members live in
 * uni_sys.club_memberships.
 */
@Entity
@Table(name = "clubs", schema = "uni_sys")
public class Club {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    @Column(name = "club_id")
    private Integer clubId;

    @Column(nullable = false, unique = true, length = 100)
    private String name;

    @Column(columnDefinition = "text")
    private String description;

    /** The student tagged as the club leader. Nullable because a club
     *  can briefly exist without a leader (admin creates it, then assigns). */
    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "president_id")
    private User president;

    @Column(name = "logo_url", columnDefinition = "text")
    private String logoUrl;

    @Column(name = "is_deleted", nullable = false)
    private boolean deleted = false;

    @Column(name = "deleted_at")
    private LocalDateTime deletedAt;

    @Column(name = "deleted_by")
    private Integer deletedBy;

    @Column(name = "updated_at")
    private LocalDateTime updatedAt;

    public Club() {}

    public Integer getClubId() { return clubId; }
    public void setClubId(Integer clubId) { this.clubId = clubId; }

    public String getName() { return name; }
    public void setName(String name) { this.name = name; }

    public String getDescription() { return description; }
    public void setDescription(String description) { this.description = description; }

    public User getPresident() { return president; }
    public void setPresident(User president) { this.president = president; }

    public String getLogoUrl() { return logoUrl; }
    public void setLogoUrl(String logoUrl) { this.logoUrl = logoUrl; }

    public boolean isDeleted() { return deleted; }
    public void setDeleted(boolean deleted) { this.deleted = deleted; }

    public LocalDateTime getDeletedAt() { return deletedAt; }
    public void setDeletedAt(LocalDateTime deletedAt) { this.deletedAt = deletedAt; }

    public Integer getDeletedBy() { return deletedBy; }
    public void setDeletedBy(Integer deletedBy) { this.deletedBy = deletedBy; }

    public LocalDateTime getUpdatedAt() { return updatedAt; }
    public void setUpdatedAt(LocalDateTime updatedAt) { this.updatedAt = updatedAt; }

}
