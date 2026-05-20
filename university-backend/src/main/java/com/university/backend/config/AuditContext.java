package com.university.backend.config;

/**
 * Per-request audit context.
 *
 * The PostgreSQL audit trigger (fn_timestamp_and_audit) reads
 *   current_setting('app.current_user_id')
 *   current_setting('app.client_ip')
 * to record WHO made a change and from what IP. The backend has to
 * push those values into the session before any write happens, so we
 * stash the per-request user id and ip in a ThreadLocal that the
 * AuditContextFilter populates and the AuditContextAspect drains.
 *
 * The aspect is what actually writes into the DB session — see
 * AuditContextAspect.applyToTransaction(). Keeping the values in a
 * ThreadLocal (rather than reaching back into the SecurityContext)
 * means the filter is the single place we resolve identity and IP,
 * and the aspect can short-circuit cleanly if either is missing.
 */
public final class AuditContext {

    private static final ThreadLocal<Integer> USER_ID  = new ThreadLocal<>();
    private static final ThreadLocal<String>  CLIENT_IP = new ThreadLocal<>();

    private AuditContext() { /* static-only */ }

    public static void set(Integer userId, String clientIp) {
        if (userId != null)   USER_ID.set(userId);
        if (clientIp != null) CLIENT_IP.set(clientIp);
    }

    public static Integer getUserId()   { return USER_ID.get(); }
    public static String  getClientIp() { return CLIENT_IP.get(); }

    /** Must be called from a finally block in the filter — ThreadLocals on a
     *  pooled servlet thread leak otherwise. */
    public static void clear() {
        USER_ID.remove();
        CLIENT_IP.remove();
    }
}
