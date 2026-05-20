package com.university.backend.entity;

import jakarta.persistence.*;
import java.time.LocalDateTime;

@Entity
@Table(name = "export_logs", schema = "uni_sys")
public class ExportLog {

    @Id @GeneratedValue(strategy = GenerationType.IDENTITY)
    @Column(name = "export_id")
    private Integer exportId;

    @Column(name = "user_id")
    private Integer userId;

    @Column(name = "table_exported", length = 100)
    private String tableExported;

    @Column(name = "format", length = 10)
    private String format;

    @Column(name = "exported_at")
    private LocalDateTime exportedAt;

    public ExportLog() {}

    public static Builder builder() { return new Builder(); }
    public static class Builder {
        private final ExportLog r = new ExportLog();
        public Builder exportId(Integer v)       { r.exportId = v; return this; }
        public Builder userId(Integer v)         { r.userId = v; return this; }
        public Builder tableExported(String v)   { r.tableExported = v; return this; }
        public Builder format(String v)          { r.format = v; return this; }
        public Builder exportedAt(LocalDateTime v){ r.exportedAt = v; return this; }
        public ExportLog build()                 { return r; }
    }

    public Integer getExportId() { return exportId; }
    public void setExportId(Integer exportId) { this.exportId = exportId; }
    public Integer getUserId() { return userId; }
    public void setUserId(Integer userId) { this.userId = userId; }
    public String getTableExported() { return tableExported; }
    public void setTableExported(String tableExported) { this.tableExported = tableExported; }
    public String getFormat() { return format; }
    public void setFormat(String format) { this.format = format; }
    public LocalDateTime getExportedAt() { return exportedAt; }
    public void setExportedAt(LocalDateTime exportedAt) { this.exportedAt = exportedAt; }
}
