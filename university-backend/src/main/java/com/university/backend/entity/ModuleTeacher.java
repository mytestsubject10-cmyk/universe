package com.university.backend.entity;

import jakarta.persistence.*;
import java.time.LocalDateTime;

@Entity
@Table(name = "module_teachers", schema = "uni_sys",
       uniqueConstraints = @UniqueConstraint(columnNames = {"module_id", "teacher_id", "session_type"}))
public class ModuleTeacher {

    @Id @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Integer id;

    @ManyToOne @JoinColumn(name = "module_id", nullable = false)
    private Module module;

    @ManyToOne @JoinColumn(name = "teacher_id", nullable = false)
    private User teacher;

    /** CM | TD | TP */
    @Column(name = "session_type", length = 10, nullable = false)
    private String sessionType = "CM";

    @Column(name = "created_at")
    private LocalDateTime createdAt;

    public ModuleTeacher() {}

    public Integer getId() { return id; }
    public void setId(Integer id) { this.id = id; }

    public Module getModule() { return module; }
    public void setModule(Module module) { this.module = module; }

    public User getTeacher() { return teacher; }
    public void setTeacher(User teacher) { this.teacher = teacher; }

    public String getSessionType() { return sessionType; }
    public void setSessionType(String sessionType) { this.sessionType = sessionType; }

    public LocalDateTime getCreatedAt() { return createdAt; }
    public void setCreatedAt(LocalDateTime createdAt) { this.createdAt = createdAt; }
}
