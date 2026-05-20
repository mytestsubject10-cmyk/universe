package com.university.backend.controller;

import com.university.backend.repository.UserRepository;
import jakarta.persistence.EntityManager;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.*;

import java.lang.management.ManagementFactory;
import java.time.LocalDateTime;
import java.util.*;

@RestController
@RequestMapping("/api/developer")
@PreAuthorize("hasAnyAuthority('DEVELOPER', 'ADMIN')")
public class DeveloperController {

    private final EntityManager em;
    private final UserRepository userRepository;

    public DeveloperController(EntityManager em, UserRepository userRepository) {
        this.em = em;
        this.userRepository = userRepository;
    }


    /** App version, sourced from spring-boot's build-info or Maven properties. */
    @Value("${spring.application.name:university-backend}")
    private String appName;

    @Value("${app.version:0.0.1-SNAPSHOT}")
    private String appVersion;

    /** GET /api/developer/audit-logs — pageable audit log */
    @GetMapping("/audit-logs")
    public ResponseEntity<?> getAuditLogs(
            @RequestParam(defaultValue = "0") int page,
            @RequestParam(defaultValue = "50") int size) {
        try {
            // Resolve the "Affected user" column with the best info we have.
            //
            //  1. If log.user_id is populated (the AuditContextAspect set
            //     app.current_user_id on the transaction), use that — this
            //     is the actor who made the change.
            //  2. Otherwise (legacy rows from before AuditContextAspect,
            //     or anonymous endpoints), derive the affected user from
            //     the row that was audited:
            //       - users / student_profiles / teacher_profiles → record_id
            //         IS the user_id of the affected person.
            //       - grades → record_id is the grade_id; join through
            //         uni_sys.grades to find the student.
            //       - enrollments → record_id is the enrollment_id; join
            //         through uni_sys.enrollments to find the student.
            //  3. Then LEFT JOIN users to surface the username.
            @SuppressWarnings("unchecked")
            List<Object[]> rows = em.createNativeQuery(
                "SELECT l.log_id, " +
                "       COALESCE( " +
                "           l.user_id, " +
                "           CASE WHEN l.table_name IN ('uni_sys.users','uni_sys.student_profiles','uni_sys.teacher_profiles') " +
                "                THEN l.record_id END, " +
                "           CASE WHEN l.table_name = 'uni_sys.grades' " +
                "                THEN (SELECT g.student_id FROM uni_sys.grades g WHERE g.grade_id = l.record_id) END, " +
                "           CASE WHEN l.table_name = 'uni_sys.enrollments' " +
                "                THEN (SELECT e.student_id FROM uni_sys.enrollments e WHERE e.enrollment_id = l.record_id) END " +
                "       ) AS effective_user_id, " +
                "       u.username, " +
                "       u.full_name, " +
                "       l.action_type, l.table_name, l.created_at, l.ip_address, l.record_id, " +
                "       actor.username AS actor_username " +
                "FROM uni_sys.system_audit_logs l " +
                "LEFT JOIN uni_sys.users actor ON actor.user_id = l.user_id " +
                "LEFT JOIN uni_sys.users u ON u.user_id = COALESCE( " +
                "    l.user_id, " +
                "    CASE WHEN l.table_name IN ('uni_sys.users','uni_sys.student_profiles','uni_sys.teacher_profiles') " +
                "         THEN l.record_id END, " +
                "    CASE WHEN l.table_name = 'uni_sys.grades' " +
                "         THEN (SELECT g.student_id FROM uni_sys.grades g WHERE g.grade_id = l.record_id) END, " +
                "    CASE WHEN l.table_name = 'uni_sys.enrollments' " +
                "         THEN (SELECT e.student_id FROM uni_sys.enrollments e WHERE e.enrollment_id = l.record_id) END " +
                ") " +
                "ORDER BY l.created_at DESC " +
                "LIMIT :size OFFSET :offset")
                .setParameter("size", size)
                .setParameter("offset", page * size)
                .getResultList();

            List<Map<String, Object>> result = new ArrayList<>();
            for (Object[] r : rows) {
                Map<String, Object> m = new LinkedHashMap<>();
                m.put("log_id",     r[0]);
                m.put("user_id",    r[1]);          // affected-user id (resolved)
                m.put("username",   r[2]);          // resolved username (null if unknown)
                m.put("full_name",  r[3]);          // friendly display name
                m.put("action",     r[4]);
                m.put("table_name", r[5]);
                m.put("created_at", r[6]);
                m.put("client_ip",  r[7]);
                m.put("record_id",  r[8]);
                m.put("actor_username", r[9]);      // who performed the action (when known)
                result.add(m);
            }
            return ResponseEntity.ok(result);
        } catch (Exception e) {
            return ResponseEntity.ok(List.of()); // table may not exist yet
        }
    }

    /** GET /api/developer/health — system health snapshot */
    @GetMapping("/health")
    public ResponseEntity<?> health() {
        Runtime rt = Runtime.getRuntime();
        long uptimeMs = ManagementFactory.getRuntimeMXBean().getUptime();
        Map<String, Object> h = new LinkedHashMap<>();
        h.put("status",          "UP");
        h.put("app_name",        appName);
        h.put("app_version",     appVersion);
        h.put("timestamp",       LocalDateTime.now());
        h.put("uptime_seconds",  uptimeMs / 1000);
        h.put("total_users",     userRepository.countByDeletedFalseAndActiveTrue());
        h.put("heap_used_mb",    (rt.totalMemory() - rt.freeMemory()) / 1048576);
        h.put("heap_max_mb",     rt.maxMemory() / 1048576);
        h.put("jvm_processors",  rt.availableProcessors());
        return ResponseEntity.ok(h);
    }

    /** GET /api/developer/db-stats — quick table row counts */
    @GetMapping("/db-stats")
    public ResponseEntity<?> dbStats() {
        String[] tables = {
            "users","student_profiles","teacher_profiles","grades",
            "timetable","activity_sessions","attendance","announcements",
            "notifications","chat_channels","messages","course_resources",
            "system_audit_logs"
        };
        List<Map<String, Object>> stats = new ArrayList<>();
        for (String t : tables) {
            try {
                Object count = em.createNativeQuery(
                    "SELECT COUNT(*) FROM uni_sys." + t).getSingleResult();
                Map<String, Object> m = new LinkedHashMap<>();
                m.put("table", t);
                m.put("rows", count);
                stats.add(m);
            } catch (Exception ignored) {
                Map<String, Object> m = new LinkedHashMap<>();
                m.put("table", t); m.put("rows", "N/A");
                stats.add(m);
            }
        }
        return ResponseEntity.ok(stats);
    }
}