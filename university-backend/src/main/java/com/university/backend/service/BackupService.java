package com.university.backend.service;

import com.university.backend.entity.SystemBackup;
import com.university.backend.repository.SystemBackupRepository;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.io.IOException;
import java.nio.file.*;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.*;
import java.util.concurrent.TimeUnit;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Triggers and lists pg_dump-based database backups.
 *
 * Each run writes one row to system_backups regardless of outcome, with a
 * status string the dashboard can render:
 *
 *   - SUCCESS  pg_dump exited 0, file is on disk
 *   - FAILED   pg_dump returned non-zero, threw, or timed out
 *   - SKIPPED  pg_dump binary isn't available (clean signal to the admin
 *              that they need to install Postgres client tools, not a bug
 *              in the app)
 *
 * Security:
 *   - Password is passed via PGPASSWORD env var on the spawned process so
 *     it never appears in `ps` output or shell history. The command line
 *     intentionally does not contain credentials.
 *   - JDBC URL is parsed in code; we don't shell-expand it. The only values
 *     we interpolate into argv are the host/port/db/user fields we extracted,
 *     each through ProcessBuilder.command(List<String>) so there's no shell
 *     involved at all.
 *
 * Operational notes:
 *   - pg_dump runs with a hard 5-minute timeout. A backup that takes longer
 *     means either a huge DB (we should be using a background job, not a
 *     synchronous admin click) or pg_dump is stuck waiting on something
 *     (network, locks). Either way, killing it and reporting FAILED is the
 *     right call.
 *   - Output filename is timestamped to the second; concurrent clicks would
 *     collide, which we accept — the lock contention from two pg_dumps would
 *     be worse than letting one overwrite the other's audit row.
 */
@Service
public class BackupService {

    private final SystemBackupRepository backupRepository;

    public BackupService(SystemBackupRepository backupRepository) {
        this.backupRepository = backupRepository;
    }


    /** Where dump files are written. Default keeps everything tidy under the
     *  same uploads/work area the app already owns. */
    @Value("${app.backup.dir:./backups}")
    private String backupDir;

    /** pg_dump binary. Override to a full path on systems where it's not on PATH. */
    @Value("${app.backup.pg-dump:pg_dump}")
    private String pgDumpBinary;

    /**
     * Hard ceiling for one backup run. Past this, we kill the child and
     * record FAILED. Five minutes is generous for the kind of DB this app
     * realistically holds.
     */
    @Value("${app.backup.timeout-seconds:300}")
    private long timeoutSeconds;

    // These three are read straight from the same config the datasource uses,
    // so we always back up the database the app is actually connected to.
    @Value("${spring.datasource.url}")
    private String dbUrl;

    @Value("${spring.datasource.username}")
    private String dbUser;

    @Value("${spring.datasource.password}")
    private String dbPassword;

    private static final DateTimeFormatter FILE_TS =
            DateTimeFormatter.ofPattern("yyyyMMdd-HHmmss");

    /**
     * Run pg_dump and record the outcome. Returns the saved row plus a couple
     * of derived fields the dashboard needs (ok flag, size_bytes from disk).
     *
     * Marked @Transactional so the audit row commits even when we go on to
     * surface "ok: false" to the caller — the audit is itself the value of
     * this method; losing it because we returned a non-2xx status would
     * defeat the purpose.
     */
    @Transactional
    public Map<String, Object> createBackup(Integer adminId) {
        SystemBackup row = SystemBackup.builder()
                .performedBy(adminId)
                .backupDate(LocalDateTime.now())
                .build();

        // 1. Sanity-check we even have a binary to run.
        if (!isPgDumpAvailable()) {
            row.setStatus("SKIPPED");
            row.setFileName("");
            backupRepository.save(row);
            return resultMap(row, /*ok=*/ false, /*sizeBytes=*/ 0,
                    "pg_dump not found on PATH. Install PostgreSQL client tools "
                  + "or set app.backup.pg-dump to its absolute path.");
        }

        // 2. Parse the JDBC URL so we know what host/port/db to dump.
        JdbcCoords coords;
        try {
            coords = parseJdbc(dbUrl);
        } catch (IllegalArgumentException ex) {
            row.setStatus("FAILED");
            row.setFileName("");
            backupRepository.save(row);
            return resultMap(row, false, 0,
                    "Could not parse spring.datasource.url: " + ex.getMessage());
        }

        // 3. Make sure the output directory exists.
        Path outDir = Paths.get(backupDir).toAbsolutePath().normalize();
        try {
            Files.createDirectories(outDir);
        } catch (IOException ex) {
            row.setStatus("FAILED");
            row.setFileName("");
            backupRepository.save(row);
            return resultMap(row, false, 0,
                    "Could not create backup directory " + outDir + ": " + ex.getMessage());
        }

        // 4. Spawn pg_dump.
        String filename = "backup-" + coords.database + "-"
                + LocalDateTime.now().format(FILE_TS) + ".sql";
        Path outFile = outDir.resolve(filename);

        List<String> cmd = new ArrayList<>();
        cmd.add(pgDumpBinary);
        cmd.add("-h"); cmd.add(coords.host);
        cmd.add("-p"); cmd.add(String.valueOf(coords.port));
        cmd.add("-U"); cmd.add(dbUser);
        cmd.add("-d"); cmd.add(coords.database);
        cmd.add("--no-password");          // don't prompt; fail fast if auth needed
        cmd.add("-f"); cmd.add(outFile.toString());

        ProcessBuilder pb = new ProcessBuilder(cmd);
        // PGPASSWORD env var is how pg_dump expects the password without a
        // prompt. We intentionally keep it off the command line — argv is
        // visible in `ps` on every shared host, env is per-process.
        pb.environment().put("PGPASSWORD", dbPassword == null ? "" : dbPassword);
        pb.redirectErrorStream(true);

        Process proc;
        try {
            proc = pb.start();
        } catch (IOException ex) {
            row.setStatus("FAILED");
            row.setFileName("");
            backupRepository.save(row);
            return resultMap(row, false, 0,
                    "Failed to start pg_dump: " + ex.getMessage());
        }

        // 5. Wait, with a hard timeout.
        boolean finishedInTime;
        try {
            finishedInTime = proc.waitFor(timeoutSeconds, TimeUnit.SECONDS);
        } catch (InterruptedException ex) {
            Thread.currentThread().interrupt();
            proc.destroyForcibly();
            row.setStatus("FAILED");
            row.setFileName("");
            backupRepository.save(row);
            return resultMap(row, false, 0, "Backup was interrupted.");
        }

        if (!finishedInTime) {
            proc.destroyForcibly();
            // Best-effort: drop the partial file so we don't leave misleading
            // 0-byte or half-written SQL on disk.
            try { Files.deleteIfExists(outFile); } catch (IOException ignored) {}
            row.setStatus("FAILED");
            row.setFileName("");
            backupRepository.save(row);
            return resultMap(row, false, 0,
                    "pg_dump timed out after " + timeoutSeconds + "s.");
        }

        int exit = proc.exitValue();
        if (exit != 0) {
            // Slurp stderr/stdout for the audit message. Don't echo the whole
            // thing back to the client — it can contain credentials embedded
            // in error messages; just the first line is enough for triage.
            String firstLine = readFirstLine(proc);
            // Drop the partial file on failure.
            try { Files.deleteIfExists(outFile); } catch (IOException ignored) {}
            row.setStatus("FAILED");
            row.setFileName("");
            backupRepository.save(row);
            return resultMap(row, false, 0,
                    "pg_dump exited " + exit
                    + (firstLine.isEmpty() ? "." : ": " + firstLine));
        }

        // 6. Success path.
        long size = 0;
        try { size = Files.size(outFile); } catch (IOException ignored) {}

        row.setStatus("SUCCESS");
        row.setFileName(filename);
        backupRepository.save(row);

        return resultMap(row, true, size, null);
    }

    /**
     * Most recent 50 backups. The dashboard renders the top 6 of these; the
     * full list page (if/when it exists) renders all 50. `size_bytes` is
     * stat'd at read time so deleted dump files render as 0, which matches
     * what's actually on disk.
     */
    public List<Map<String, Object>> listBackups() {
        Path dir = Paths.get(backupDir).toAbsolutePath().normalize();
        return backupRepository.findTop50ByOrderByBackupDateDesc().stream()
                .map(row -> {
                    long size = 0;
                    if (row.getFileName() != null && !row.getFileName().isBlank()) {
                        Path f = dir.resolve(row.getFileName());
                        try { if (Files.exists(f)) size = Files.size(f); }
                        catch (IOException ignored) {}
                    }
                    Map<String, Object> m = new LinkedHashMap<>();
                    m.put("backup_id",    row.getBackupId());
                    m.put("performed_by", row.getPerformedBy());
                    m.put("backup_date",  row.getBackupDate());
                    m.put("file_name",    row.getFileName());
                    m.put("status",       row.getStatus());
                    m.put("size_bytes",   size);
                    return m;
                })
                .toList();
    }

    // ──────────────────────────────────────────────────────────────────────
    // Helpers
    // ──────────────────────────────────────────────────────────────────────

    private Map<String, Object> resultMap(SystemBackup row, boolean ok, long sizeBytes, String error) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("ok",           ok);
        m.put("backup_id",    row.getBackupId());
        m.put("status",       row.getStatus());
        m.put("file_name",    row.getFileName() == null ? "" : row.getFileName());
        m.put("backup_date",  row.getBackupDate());
        m.put("size_bytes",   sizeBytes);
        if (error != null) m.put("error", error);
        return m;
    }

    /**
     * Probe whether `pg_dump` (or the configured override) is runnable. Uses
     * `--version` because it's a no-op that exits 0 quickly when the binary
     * exists. Anything other than "process started and finished quickly" is
     * treated as "not available", which is the correct outcome for either a
     * missing binary or an unusual environment.
     */
    private boolean isPgDumpAvailable() {
        try {
            Process p = new ProcessBuilder(pgDumpBinary, "--version")
                    .redirectErrorStream(true)
                    .start();
            boolean done = p.waitFor(5, TimeUnit.SECONDS);
            if (!done) { p.destroyForcibly(); return false; }
            return p.exitValue() == 0;
        } catch (IOException | InterruptedException ex) {
            if (ex instanceof InterruptedException) Thread.currentThread().interrupt();
            return false;
        }
    }

    private static String readFirstLine(Process p) {
        try (var r = new java.io.BufferedReader(new java.io.InputStreamReader(p.getInputStream()))) {
            String line = r.readLine();
            return line == null ? "" : line.trim();
        } catch (IOException ex) {
            return "";
        }
    }

    /**
     * Parse `jdbc:postgresql://host[:port]/db[?params]` into its pieces.
     * Throws IllegalArgumentException with a clear message on anything we
     * don't recognise — callers turn that into a FAILED audit row.
     */
    static JdbcCoords parseJdbc(String url) {
        if (url == null) throw new IllegalArgumentException("URL is null");
        // We deliberately only support the postgresql:// variant; anything
        // else means the app was reconfigured for a different DB and the
        // backup tooling needs work first.
        Pattern p = Pattern.compile(
                "^jdbc:postgresql://([^/:?]+)(?::(\\d+))?/([^?]+).*$");
        Matcher m = p.matcher(url);
        if (!m.matches()) {
            throw new IllegalArgumentException("Unsupported JDBC URL: " + url);
        }
        String host = m.group(1);
        int port = m.group(2) == null ? 5432 : Integer.parseInt(m.group(2));
        String db = m.group(3);
        return new JdbcCoords(host, port, db);
    }

    record JdbcCoords(String host, int port, String database) {}
}
