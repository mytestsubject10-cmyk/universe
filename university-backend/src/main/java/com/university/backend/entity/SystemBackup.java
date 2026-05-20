package com.university.backend.entity;

import jakarta.persistence.*;
import java.time.LocalDateTime;

@Entity
@Table(name = "system_backups", schema = "uni_sys")
public class SystemBackup {

    @Id @GeneratedValue(strategy = GenerationType.IDENTITY)
    @Column(name = "backup_id")
    private Integer backupId;

    @Column(name = "performed_by")
    private Integer performedBy;

    @Column(name = "backup_date")
    private LocalDateTime backupDate;

    @Column(name = "file_name", length = 255)
    private String fileName;

    @Column(name = "status", length = 50)
    private String status;

    public SystemBackup() {}

    public static Builder builder() { return new Builder(); }
    public static class Builder {
        private final SystemBackup r = new SystemBackup();
        public Builder backupId(Integer v)       { r.backupId = v; return this; }
        public Builder performedBy(Integer v)    { r.performedBy = v; return this; }
        public Builder backupDate(LocalDateTime v){ r.backupDate = v; return this; }
        public Builder fileName(String v)        { r.fileName = v; return this; }
        public Builder status(String v)          { r.status = v; return this; }
        public SystemBackup build()              { return r; }
    }

    public Integer getBackupId() { return backupId; }
    public void setBackupId(Integer backupId) { this.backupId = backupId; }
    public Integer getPerformedBy() { return performedBy; }
    public void setPerformedBy(Integer performedBy) { this.performedBy = performedBy; }
    public LocalDateTime getBackupDate() { return backupDate; }
    public void setBackupDate(LocalDateTime backupDate) { this.backupDate = backupDate; }
    public String getFileName() { return fileName; }
    public void setFileName(String fileName) { this.fileName = fileName; }
    public String getStatus() { return status; }
    public void setStatus(String status) { this.status = status; }
}
