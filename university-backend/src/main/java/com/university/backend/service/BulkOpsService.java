package com.university.backend.service;

import com.university.backend.entity.Enrollment;
import com.university.backend.entity.ExportLog;
import com.university.backend.entity.Module;
import com.university.backend.entity.User;
import com.university.backend.enums.UserRole;
import com.university.backend.repository.EnrollmentRepository;
import com.university.backend.repository.ExportLogRepository;
import com.university.backend.repository.ModuleRepository;
import com.university.backend.repository.UserRepository;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.data.domain.PageRequest;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.nio.charset.StandardCharsets;
import java.security.SecureRandom;
import java.time.LocalDateTime;
import java.util.*;

/**
 * Bulk-operation orchestrator: CSV user import, bulk enrollment, and the
 * cross-cutting "this user just exported data" audit row.
 *
 * Two design notes worth keeping in mind when modifying this:
 *
 * 1. The CSV import is intentionally NOT @Transactional at the method level.
 *    Each row is created inside AdminService.createUser, which IS @Transactional
 *    per call. If row 7 fails validation, rows 1–6 are still committed and
 *    rows 8–N still get tried. Wrapping importUsersCsv in @Transactional would
 *    flip that to all-or-nothing, which is exactly the wrong default for an
 *    interactive admin tool — they want to see what worked and what didn't,
 *    not get a wall of "nothing happened, row 7 was malformed".
 *
 * 2. The CSV parser is a small inline RFC-4180 implementation rather than a
 *    library. The file is capped at 5 MB by the controller, the spec is short,
 *    and dragging in opencvs/commons-csv just for one feature would be heavier
 *    than the parser itself. If we ever need streaming, fancy escape handling,
 *    or multi-line cell support beyond RFC-4180, switch to a library then.
 */
@Service
public class BulkOpsService {

    private final AdminService          adminService;
    private final UserRepository        userRepository;
    private final ModuleRepository      moduleRepository;
    private final EnrollmentRepository  enrollmentRepository;
    private final ExportLogRepository   exportLogRepository;
    private final EmailService          emailService;

    public BulkOpsService(AdminService adminService, UserRepository userRepository, ModuleRepository moduleRepository, EnrollmentRepository enrollmentRepository, ExportLogRepository exportLogRepository, EmailService emailService) {
        this.adminService = adminService;
        this.userRepository = userRepository;
        this.moduleRepository = moduleRepository;
        this.enrollmentRepository = enrollmentRepository;
        this.exportLogRepository = exportLogRepository;
        this.emailService = emailService;
    }


    /**
     * The frontend the welcome email tells new users to log into. Defaulted
     * to localhost so a fresh install with no override doesn't crash; in a
     * real deployment this MUST be set via env.
     */
    @Value("${app.frontend.login-url:http://localhost:5173/login}")
    private String frontendLoginUrl;

    /** Columns the CSV importer recognises, in declared order. */
    private static final List<String> REQUIRED_HEADERS = List.of(
            "username", "full_name", "email", "role", "password",
            "student_id_number", "section_id", "group_id",
            "department", "academic_rank"
    );

    /** Tables we allow as `table_exported`. Free-form text would still work,
     *  but a small allowlist prevents accidental garbage in the audit log. */
    private static final Set<String> EXPORT_TABLES = Set.of(
            "grades", "attendance", "transcripts", "users",
            "timetable", "announcements", "modules"
    );

    private static final SecureRandom RANDOM = new SecureRandom();
    /** Characters used for auto-generated passwords. No 0/O/1/l/I to keep
     *  the email-typed temp password less error-prone for users. */
    private static final char[] PWD_ALPHABET =
            "ABCDEFGHJKLMNPQRSTUVWXYZabcdefghijkmnpqrstuvwxyz23456789".toCharArray();

    // ──────────────────────────────────────────────────────────────────────
    // CSV USER IMPORT
    // ──────────────────────────────────────────────────────────────────────

    /**
     * Parse the supplied CSV bytes and create one user per row.
     *
     * Behaviour contract (matches what the frontend renders):
     *   - Header row is required and must contain all REQUIRED_HEADERS, in any
     *     order. Extra columns are ignored.
     *   - Blank lines and lines starting with `#` are skipped silently.
     *   - If `password` is blank, we generate a 12-char temp password. The
     *     welcome email carries it (when sendEmails is true); otherwise the
     *     admin gets it back in the response so they can pass it along.
     *   - Per-row failures (duplicate username, missing required field,
     *     unknown section_id, etc.) land in `skipped`. The rest of the file
     *     still imports.
     *
     * Response shape: { created: [...], skipped: [...], total: <int> }
     * Each `created` row: { row, username, user_id, temp_password? }
     * Each `skipped` row: { row, username?, error }
     */
    public Map<String, Object> importUsersCsv(byte[] csvBytes, boolean sendEmails) {
        List<List<String>> rows = parseCsv(new String(csvBytes, StandardCharsets.UTF_8));
        if (rows.isEmpty()) {
            throw new IllegalArgumentException("CSV is empty.");
        }

        // Build header → column-index map. Lowercase + trim so "Username" and
        // " username " both work.
        List<String> header = rows.get(0).stream()
                .map(s -> s == null ? "" : s.trim().toLowerCase(Locale.ROOT))
                .toList();
        Map<String, Integer> col = new HashMap<>();
        for (int i = 0; i < header.size(); i++) col.put(header.get(i), i);

        List<String> missing = REQUIRED_HEADERS.stream()
                .filter(h -> !col.containsKey(h))
                .toList();
        if (!missing.isEmpty()) {
            throw new IllegalArgumentException(
                    "CSV header is missing required columns: " + String.join(", ", missing));
        }

        List<Map<String, Object>> created = new ArrayList<>();
        List<Map<String, Object>> skipped = new ArrayList<>();

        // rowIndex starts at 2 because row 1 is the header; this matches what
        // the admin sees in Excel/LibreOffice when investigating failures.
        for (int i = 1; i < rows.size(); i++) {
            int rowIndex = i + 1;
            List<String> row = rows.get(i);

            // Skip pure-blank rows and CSV comments (# in column 1).
            if (row.isEmpty() || row.stream().allMatch(s -> s == null || s.isBlank())) continue;
            String first = row.get(0);
            if (first != null && first.trim().startsWith("#")) continue;

            String username = cell(row, col, "username");
            String email    = cell(row, col, "email");
            String fullName = cell(row, col, "full_name");
            String roleStr  = cell(row, col, "role");
            String passwordRaw = cell(row, col, "password");

            // Fast-fail on the three truly mandatory fields. Anything else is
            // checked by adminService.createUser and surfaces as a row error
            // from there.
            if (isBlank(username) || isBlank(email) || isBlank(roleStr)) {
                skipped.add(rowError(rowIndex, username,
                        "Missing required field (username, email, and role must all be set)."));
                continue;
            }

            String tempPassword = isBlank(passwordRaw) ? generateTempPassword() : passwordRaw.trim();

            // Mirror the JSON body shape that AdminController.createUser uses,
            // so the CSV path inherits validation, section/group sanity checks,
            // and email lowercase normalisation for free.
            Map<String, Object> body = new LinkedHashMap<>();
            body.put("username", username.trim());
            body.put("email",    email.trim());
            body.put("full_name", fullName == null ? "" : fullName.trim());
            body.put("role",     roleStr.trim().toUpperCase(Locale.ROOT));
            body.put("password", tempPassword);

            String sidNum = cell(row, col, "student_id_number");
            if (!isBlank(sidNum)) body.put("student_id_number", sidNum.trim());

            Integer sectionId = parseIntOrNull(cell(row, col, "section_id"));
            if (sectionId != null) body.put("section_id", sectionId);

            Integer groupId = parseIntOrNull(cell(row, col, "group_id"));
            if (groupId != null) body.put("group_id", groupId);

            String dept = cell(row, col, "department");
            if (!isBlank(dept)) body.put("department", dept.trim());

            String rank = cell(row, col, "academic_rank");
            if (!isBlank(rank)) body.put("academic_rank", rank.trim().toUpperCase(Locale.ROOT));

            try {
                var resp = adminService.createUser(body);

                Map<String, Object> okRow = new LinkedHashMap<>();
                okRow.put("row", rowIndex);
                okRow.put("username", resp.getUsername());
                okRow.put("user_id", resp.getUserId());

                // Generated passwords go back to the admin if we're not
                // emailing them, otherwise they only travel by email.
                if (isBlank(passwordRaw) && !sendEmails) {
                    okRow.put("temp_password", tempPassword);
                }
                created.add(okRow);

                if (sendEmails && !isBlank(email)) {
                    // Fire-and-forget: failing to send the welcome email
                    // shouldn't fail the import row — the user is created,
                    // the admin can resend later.
                    try {
                        sendWelcomeEmail(email.trim(), fullName, username.trim(), tempPassword);
                    } catch (Exception mailErr) {
                        // Surface as a soft warning by tagging the created row.
                        okRow.put("warning", "User created, but welcome email failed: "
                                + mailErr.getMessage());
                    }
                }
            } catch (RuntimeException ex) {
                // adminService.createUser throws RuntimeException with a
                // user-facing message for known failures (duplicate username,
                // unknown section, bad role, etc.). Translate raw JPA/Hibernate
                // text into something a non-technical admin can act on.
                skipped.add(rowError(rowIndex, username, friendlyError(ex, username)));
            }
        }

        Map<String, Object> result = new LinkedHashMap<>();
        result.put("created", created);
        result.put("skipped", skipped);
        result.put("total",   rows.size() - 1); // exclude header
        return result;
    }

    // ──────────────────────────────────────────────────────────────────────
    // BULK ENROLL
    // ──────────────────────────────────────────────────────────────────────

    /**
     * Enroll many students into one module. Returns a structured breakdown:
     *   - enrolled         — newly inserted rows (with username + student_id)
     *   - already_enrolled — students that already had a row for this module
     *   - not_found        — IDs that don't resolve to a STUDENT user
     *   - total_requested  — input size
     *
     * Single transaction is fine here: the per-row work is one existence
     * check + one insert, and "either all the inserts I made stick, or none
     * of them do" matches the admin's mental model of clicking the button.
     */
    @Transactional
    public Map<String, Object> bulkEnroll(Integer moduleId, List<Integer> studentIds) {
        if (moduleId == null) {
            throw new IllegalArgumentException("moduleId is required");
        }
        Module module = moduleRepository.findById(moduleId)
                .orElseThrow(() -> new IllegalArgumentException("Module not found: " + moduleId));

        List<Map<String, Object>> enrolled       = new ArrayList<>();
        List<Map<String, Object>> alreadyEnroll  = new ArrayList<>();
        List<Map<String, Object>> notFound       = new ArrayList<>();
        Set<Integer> seen = new HashSet<>();

        for (Integer sid : studentIds) {
            if (sid == null) continue;
            // Dedup the input list — calling the endpoint with duplicate ids
            // shouldn't double-classify them.
            if (!seen.add(sid)) continue;

            Optional<User> uOpt = userRepository.findById(sid);
            if (uOpt.isEmpty() || uOpt.get().isDeleted() || uOpt.get().getRole() != UserRole.STUDENT) {
                Map<String, Object> m = new LinkedHashMap<>();
                m.put("student_id", sid);
                m.put("error", "Not a student or user does not exist.");
                notFound.add(m);
                continue;
            }
            User student = uOpt.get();

            if (enrollmentRepository.existsByStudentUserIdAndModuleModuleId(sid, moduleId)) {
                Map<String, Object> m = new LinkedHashMap<>();
                m.put("student_id", sid);
                m.put("username",   student.getUsername());
                alreadyEnroll.add(m);
                continue;
            }

            Enrollment e = new Enrollment();
            e.setStudent(student);
            e.setModule(module);
            e.setEnrolledAt(LocalDateTime.now());
            e.setUpdatedAt(LocalDateTime.now());
            enrollmentRepository.save(e);

            Map<String, Object> m = new LinkedHashMap<>();
            m.put("student_id", sid);
            m.put("username",   student.getUsername());
            enrolled.add(m);
        }

        Map<String, Object> result = new LinkedHashMap<>();
        result.put("enrolled",         enrolled);
        result.put("already_enrolled", alreadyEnroll);
        result.put("not_found",        notFound);
        result.put("total_requested",  studentIds == null ? 0 : studentIds.size());
        return result;
    }

    // ──────────────────────────────────────────────────────────────────────
    // EXPORT LOGS
    // ──────────────────────────────────────────────────────────────────────

    /**
     * Record that a client-side export happened. Called from two controllers
     * (admin and non-admin) but the audit semantics are identical, so the
     * write lives here.
     */
    @Transactional
    public Map<String, Object> logExport(Integer userId, String tableExported, String format) {
        if (isBlank(tableExported)) {
            throw new IllegalArgumentException("table_exported is required");
        }
        String table = tableExported.trim().toLowerCase(Locale.ROOT);
        if (!EXPORT_TABLES.contains(table)) {
            throw new IllegalArgumentException(
                    "Unknown table_exported: " + tableExported
                    + " (allowed: " + String.join(", ", EXPORT_TABLES) + ")");
        }
        String fmt = isBlank(format) ? "pdf" : format.trim().toLowerCase(Locale.ROOT);
        // Cap format to the schema width (10) to avoid a DB error on garbage input.
        if (fmt.length() > 10) fmt = fmt.substring(0, 10);

        ExportLog row = ExportLog.builder()
                .userId(userId)
                .tableExported(table)
                .format(fmt)
                .exportedAt(LocalDateTime.now())
                .build();
        exportLogRepository.save(row);

        return toExportMap(row);
    }

    /**
     * Recent exports, newest first. `limit` is clamped to [1, 500] so the
     * dashboard can't accidentally pull the whole log table.
     */
    public List<Map<String, Object>> listExports(Integer limit) {
        int safeLimit = (limit == null) ? 50 : Math.max(1, Math.min(500, limit));
        return exportLogRepository
                .findAllByOrderByExportedAtDesc(PageRequest.of(0, safeLimit))
                .stream()
                .map(this::toExportMap)
                .toList();
    }

    /**
     * Map to the JSON shape the dashboard renders. Note `table` (not
     * `table_exported`) — that's the field name the frontend reads.
     */
    private Map<String, Object> toExportMap(ExportLog row) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("export_id",   row.getExportId());
        m.put("user_id",     row.getUserId());
        m.put("table",       row.getTableExported());
        m.put("format",      row.getFormat());
        m.put("exported_at", row.getExportedAt());
        return m;
    }

    // ──────────────────────────────────────────────────────────────────────
    // Welcome email
    // ──────────────────────────────────────────────────────────────────────

    private void sendWelcomeEmail(String to, String fullName, String username, String tempPassword) {
        String name = (fullName == null || fullName.isBlank()) ? username : fullName;
        String subject = "Welcome to UniVerse — your account is ready";
        StringBuilder body = new StringBuilder();
        body.append("Hi ").append(name).append(",\n\n");
        body.append("An account has been created for you on UniVerse.\n\n");
        body.append("    Username: ").append(username).append("\n");
        body.append("    Temporary password: ").append(tempPassword).append("\n\n");
        body.append("Sign in at: ").append(frontendLoginUrl).append("\n\n");
        body.append("Please change your password the first time you log in.\n\n");
        body.append("— UniVerse System\n");
        emailService.sendPlainText(to, subject, body.toString());
    }

    private String generateTempPassword() {
        char[] out = new char[12];
        for (int i = 0; i < out.length; i++) {
            out[i] = PWD_ALPHABET[RANDOM.nextInt(PWD_ALPHABET.length)];
        }
        return new String(out);
    }

    // ──────────────────────────────────────────────────────────────────────
    // Helpers
    // ──────────────────────────────────────────────────────────────────────

    private static Map<String, Object> rowError(int rowIndex, String username, String msg) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("row", rowIndex);
        if (username != null && !username.isBlank()) m.put("username", username);
        m.put("error", msg);
        return m;
    }

    private static String cell(List<String> row, Map<String, Integer> col, String name) {
        Integer idx = col.get(name);
        if (idx == null || idx >= row.size()) return null;
        return row.get(idx);
    }

    private static boolean isBlank(String s) { return s == null || s.isBlank(); }

    private static Integer parseIntOrNull(String s) {
        if (isBlank(s)) return null;
        try { return Integer.valueOf(s.trim()); }
        catch (NumberFormatException ex) { return null; }
    }

    // ──────────────────────────────────────────────────────────────────────
    // Minimal RFC-4180 CSV parser
    //
    // Handles:
    //   - quoted fields ("a,b,c" is one field)
    //   - escaped quotes inside quoted fields ("" → ")
    //   - newlines inside quoted fields
    //   - CRLF and LF line endings
    //
    // Does NOT handle: alternative delimiters, BOMs in the middle of a file,
    // wholly malformed input. Good enough for a hand-curated admin import.
    // ──────────────────────────────────────────────────────────────────────
    static List<List<String>> parseCsv(String input) {
        // Strip a UTF-8 BOM if present — Excel emits these and they'll
        // pollute the header row otherwise.
        if (!input.isEmpty() && input.charAt(0) == '\uFEFF') {
            input = input.substring(1);
        }

        List<List<String>> rows = new ArrayList<>();
        List<String> current = new ArrayList<>();
        StringBuilder cell = new StringBuilder();
        boolean inQuotes = false;
        int n = input.length();

        for (int i = 0; i < n; i++) {
            char c = input.charAt(i);

            if (inQuotes) {
                if (c == '"') {
                    // Double "" inside quoted field is an escaped quote.
                    if (i + 1 < n && input.charAt(i + 1) == '"') {
                        cell.append('"');
                        i++;
                    } else {
                        inQuotes = false;
                    }
                } else {
                    cell.append(c);
                }
                continue;
            }

            // Not in quotes.
            switch (c) {
                case '"' -> inQuotes = true;
                case ',' -> {
                    current.add(cell.toString());
                    cell.setLength(0);
                }
                case '\r' -> {
                    // Eat CRLF as one line ending.
                    current.add(cell.toString());
                    cell.setLength(0);
                    rows.add(current);
                    current = new ArrayList<>();
                    if (i + 1 < n && input.charAt(i + 1) == '\n') i++;
                }
                case '\n' -> {
                    current.add(cell.toString());
                    cell.setLength(0);
                    rows.add(current);
                    current = new ArrayList<>();
                }
                default -> cell.append(c);
            }
        }

        // Flush the last cell/row if the file didn't end with a newline.
        if (cell.length() > 0 || !current.isEmpty()) {
            current.add(cell.toString());
            rows.add(current);
        }
        return rows;
    }

    // ──────────────────────────────────────────────────────────────────────
    // Friendly error translator
    // ──────────────────────────────────────────────────────────────────────
    /**
     * Walks the entire causal chain of the exception, then maps known patterns
     * (unique-constraint violations, missing FKs, enum parse errors, etc.) to
     * short, actionable text aimed at a non-technical admin.
     *
     * Why this exists: when a JPA insert fails on a unique constraint, the
     * message JPA bubbles up looks like:
     *   "could not execute statement [ERROR: duplicate key value violates
     *    unique constraint "users_active_username_idx" Detail: Key
     *    (username)=(y.boudiaf) already exists.] [insert into ... values
     *    (?,?,...)]; SQL [...]; constraint [users_active_username_idx]"
     * which is unreadable for anyone who isn't a backend developer.
     */
    private String friendlyError(Throwable ex, String username) {
        // Build the full message chain — root causes contain the most useful info
        StringBuilder all = new StringBuilder();
        Throwable t = ex;
        while (t != null) {
            if (t.getMessage() != null) all.append(t.getMessage()).append("\n");
            t = t.getCause();
        }
        String msg = all.toString();
        String lc  = msg.toLowerCase();

        // 1) Duplicate username (most common — what the user actually hit)
        if (lc.contains("duplicate key") && lc.contains("username")) {
            return "Username '" + (username == null || username.isBlank() ? "?" : username)
                 + "' is already taken — pick a different one.";
        }
        // 2) Duplicate email
        if (lc.contains("duplicate key") && lc.contains("email")) {
            return "That email address is already registered to another user.";
        }
        // 3) Duplicate student ID number
        if (lc.contains("duplicate key") && (lc.contains("student_id_number") || lc.contains("uq_student_id"))) {
            return "That student card ID is already used by another student.";
        }
        // 4) Any other unique-constraint hit — keep it short
        if (lc.contains("duplicate key") || lc.contains("violates unique constraint")) {
            return "This value already exists for another user. Each row in your CSV must be unique.";
        }

        // 5) Bad enum value (role, academic_rank, status, ...)
        //    JPA messages look like: "No enum constant com.x.y.UserRole.WIZARD"
        java.util.regex.Matcher enumM = java.util.regex.Pattern
                .compile("No enum constant [\\w.]*\\.(\\w+)\\.([A-Za-z_]+)")
                .matcher(msg);
        if (enumM.find()) {
            String enumName  = enumM.group(1);
            String badValue  = enumM.group(2);
            String hint = "";
            if (enumName.equalsIgnoreCase("UserRole")) {
                hint = " Use one of: STUDENT, TEACHER, ADMIN.";
            } else if (enumName.equalsIgnoreCase("AcademicRank")) {
                hint = " Use one of: PERMANENT, ADJUNCT.";
            } else if (enumName.toLowerCase().contains("status")) {
                hint = " Use one of: ACTIVE, PAUSED, EXCLUDED.";
            }
            return "Invalid value '" + badValue + "' for " + enumName + "." + hint;
        }

        // 6) Foreign key violation
        if (lc.contains("violates foreign key constraint")) {
            if (lc.contains("section_id"))  return "The section ID you provided doesn't exist. Check Structure → Sections.";
            if (lc.contains("group_id"))    return "The group ID you provided doesn't exist. Check Structure → Groups.";
            if (lc.contains("specialty"))   return "The specialty you provided doesn't exist.";
            return "One of the IDs in this row doesn't match an existing record.";
        }

        // 7) NOT NULL violation
        if (lc.contains("not-null") || lc.contains("violates not-null")) {
            java.util.regex.Matcher colM = java.util.regex.Pattern
                    .compile("column \"(\\w+)\"").matcher(msg);
            if (colM.find()) {
                return "Required field '" + colM.group(1) + "' is empty. Please fill it in.";
            }
            return "A required field is empty.";
        }

        // 8) Number parse errors (e.g. "abc" in section_id)
        if (lc.contains("numberformatexception") || lc.contains("for input string")) {
            java.util.regex.Matcher numM = java.util.regex.Pattern
                    .compile("for input string: \"([^\"]+)\"").matcher(msg);
            if (numM.find()) {
                return "Could not read '" + numM.group(1) + "' as a number. Section IDs and group IDs must be whole numbers.";
            }
            return "A numeric field (section ID, group ID, etc.) contains non-numeric text.";
        }

        // 9) Already-known short error from adminService.createUser — pass through
        //    if it's short and doesn't contain SQL noise.
        String firstLine = ex.getMessage() == null ? "" : ex.getMessage().split("\\R")[0];
        if (firstLine.length() < 140
                && !firstLine.toLowerCase().contains("sql")
                && !firstLine.toLowerCase().contains("statement")) {
            return firstLine;
        }

        // 10) Last resort — generic but never the raw SQL noise.
        return "Could not create this user. Please check the row's values and try again.";
    }
}
