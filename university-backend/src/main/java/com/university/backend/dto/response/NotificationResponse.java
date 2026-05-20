package com.university.backend.dto.response;

import com.fasterxml.jackson.annotation.JsonProperty;
import java.time.LocalDateTime;

public class NotificationResponse {
    private Integer notificationId;
    private Integer userId;
    private String title;
    private String body;
    private String type;
    private String link;
    @JsonProperty("is_read")
    private boolean isRead;
    private LocalDateTime createdAt;

    private NotificationResponse() {}

    public static Builder builder() { return new Builder(); }

    public static class Builder {
        private final NotificationResponse r = new NotificationResponse();
        public Builder notificationId(Integer v) { r.notificationId = v; return this; }
        public Builder userId(Integer v)         { r.userId = v; return this; }
        public Builder title(String v)           { r.title = v; return this; }
        public Builder body(String v)            { r.body = v; return this; }
        public Builder type(String v)            { r.type = v; return this; }
        public Builder link(String v)            { r.link = v; return this; }
        public Builder isRead(boolean v)         { r.isRead = v; return this; }
        public Builder createdAt(LocalDateTime v){ r.createdAt = v; return this; }
        public NotificationResponse build()      { return r; }
    }

    public Integer getNotificationId() { return notificationId; }
    public Integer getUserId() { return userId; }
    public String getTitle() { return title; }
    public String getBody() { return body; }
    public String getType() { return type; }
    public String getLink() { return link; }
    public boolean isRead() { return isRead; }
    public LocalDateTime getCreatedAt() { return createdAt; }
}
