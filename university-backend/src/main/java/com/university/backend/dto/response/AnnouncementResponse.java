package com.university.backend.dto.response;

import java.time.LocalDateTime;

public class AnnouncementResponse {
    private Integer announcementId;
    private Integer senderId;
    private String senderName;
    private String senderRole;
    private String title;
    private String message;
    private String visibilityLevel;
    private Integer targetGroupId;
    private Integer targetSectionId;
    private Integer targetSpecialtyId;
    private Integer targetClubId;
    private String targetClubName;
    private LocalDateTime createdAt;
    private LocalDateTime updatedAt;
    private boolean isBroadcast;
    private boolean isPinned;

    private AnnouncementResponse() {}

    public static Builder builder() { return new Builder(); }

    public static class Builder {
        private final AnnouncementResponse r = new AnnouncementResponse();
        public Builder announcementId(Integer v) { r.announcementId = v; return this; }
        public Builder senderId(Integer v) { r.senderId = v; return this; }
        public Builder senderName(String v) { r.senderName = v; return this; }
        public Builder senderRole(String v) { r.senderRole = v; return this; }
        public Builder title(String v) { r.title = v; return this; }
        public Builder message(String v) { r.message = v; return this; }
        public Builder visibilityLevel(String v) { r.visibilityLevel = v; return this; }
        public Builder targetGroupId(Integer v) { r.targetGroupId = v; return this; }
        public Builder targetSectionId(Integer v) { r.targetSectionId = v; return this; }
        public Builder targetSpecialtyId(Integer v) { r.targetSpecialtyId = v; return this; }
        public Builder targetClubId(Integer v) { r.targetClubId = v; return this; }
        public Builder targetClubName(String v) { r.targetClubName = v; return this; }
        public Builder createdAt(LocalDateTime v) { r.createdAt = v; return this; }
        public Builder updatedAt(LocalDateTime v) { r.updatedAt = v; return this; }
        public Builder isBroadcast(boolean v) { r.isBroadcast = v; return this; }
        public Builder isPinned(boolean v) { r.isPinned = v; return this; }
        public AnnouncementResponse build() { return r; }
    }

    public Integer getAnnouncementId() { return announcementId; }
    public Integer getSenderId() { return senderId; }
    public String getSenderName() { return senderName; }
    public String getSenderRole() { return senderRole; }
    public String getTitle() { return title; }
    public String getMessage() { return message; }
    public String getVisibilityLevel() { return visibilityLevel; }
    public Integer getTargetGroupId() { return targetGroupId; }
    public Integer getTargetSectionId() { return targetSectionId; }
    public Integer getTargetSpecialtyId() { return targetSpecialtyId; }
    public Integer getTargetClubId() { return targetClubId; }
    public String getTargetClubName() { return targetClubName; }
    public LocalDateTime getCreatedAt() { return createdAt; }
    public LocalDateTime getUpdatedAt() { return updatedAt; }
    public boolean isBroadcast() { return isBroadcast; }
    public boolean isPinned() { return isPinned; }
}
