package com.university.backend.config;

import jakarta.persistence.EntityManager;
import jakarta.persistence.PersistenceContext;
import org.aspectj.lang.JoinPoint;
import org.aspectj.lang.annotation.Aspect;
import org.aspectj.lang.annotation.Before;
import org.springframework.stereotype.Component;

/**
 * Pushes {@link AuditContext} into the PostgreSQL session before any
 * writing service method runs, so the audit trigger
 * (uni_sys.fn_timestamp_and_audit) can fill in user_id and ip_address.
 *
 * Strategy:
 *   - Intercept the entry of every @Transactional method under
 *     com.university.backend.service.*
 *   - Issue `SELECT set_config('app.current_user_id', :v, true)` so the
 *     setting is LOCAL to the running transaction. That keeps the
 *     setting scoped to this request even though HikariCP recycles
 *     connections across requests — `is_local=true` resets at COMMIT.
 *
 * Read-only methods still run through the aspect but the set_config
 * call is a no-op in practice: the trigger never fires on a SELECT.
 * We could narrow the pointcut to non-readOnly transactions but the
 * extra cost is one tiny statement per tx, which is negligible.
 */
@Aspect
@Component
public class AuditContextAspect {

    @PersistenceContext
    private EntityManager em;

    @Before("@annotation(org.springframework.transaction.annotation.Transactional) " +
            "&& execution(* com.university.backend.service..*(..))")
    public void applyToTransaction(JoinPoint jp) {
        Integer userId = AuditContext.getUserId();
        String  ip     = AuditContext.getClientIp();

        // Nothing to bind — anonymous/permitAll endpoints (login, etc.).
        // The trigger will still log the row, just with NULL user/ip.
        if (userId == null && ip == null) return;

        try {
            if (userId != null) {
                em.createNativeQuery("SELECT set_config('app.current_user_id', :v, true)")
                        .setParameter("v", String.valueOf(userId))
                        .getSingleResult();
            }
            if (ip != null) {
                em.createNativeQuery("SELECT set_config('app.client_ip', :v, true)")
                        .setParameter("v", ip)
                        .getSingleResult();
            }
        } catch (Exception ignored) {
            // Audit context is best-effort: a failure here must NEVER
            // block the real business operation. The trigger's own
            // EXCEPTION handler treats NULL values as "unknown" and
            // still records the row.
        }
    }
}
