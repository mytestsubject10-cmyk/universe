package com.university.backend.config;

import com.university.backend.entity.User;
import com.university.backend.repository.UserRepository;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.core.annotation.Order;
import org.springframework.lang.NonNull;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.core.userdetails.UserDetails;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;

import java.io.IOException;

/**
 * Populates {@link AuditContext} for the current request thread, so the
 * AuditContextAspect can push (user_id, ip) into the DB session at the
 * start of every @Transactional service call.
 *
 * Runs AFTER JwtAuthFilter (Order 10 vs the default 0) so the
 * SecurityContext is already populated when we read from it.
 */
@Component
@Order(10)
public class AuditContextFilter extends OncePerRequestFilter {

    private final UserRepository userRepository;

    public AuditContextFilter(UserRepository userRepository) {
        this.userRepository = userRepository;
    }

    @Override
    protected void doFilterInternal(
            @NonNull HttpServletRequest request,
            @NonNull HttpServletResponse response,
            @NonNull FilterChain filterChain
    ) throws ServletException, IOException {
        try {
            Authentication auth = SecurityContextHolder.getContext().getAuthentication();
            if (auth != null && auth.isAuthenticated()
                    && auth.getPrincipal() instanceof UserDetails ud) {
                // The principal carries only the username — look up the id once.
                // Cheap: this single hit is far less expensive than the audit
                // rows the lookup enables (one read per request, no writes).
                userRepository.findByUsername(ud.getUsername())
                        .map(User::getUserId)
                        .ifPresent(id -> AuditContext.set(id, resolveClientIp(request)));
            }
            filterChain.doFilter(request, response);
        } finally {
            // Always clear — ThreadLocal on a pooled Tomcat worker leaks
            // identity to the next request otherwise.
            AuditContext.clear();
        }
    }

    /**
     * Prefer the first hop in X-Forwarded-For when behind a proxy, fall back
     * to the direct remote address. Truncated to 45 chars to match the
     * VARCHAR(45) column (IPv6-max) on system_audit_logs.ip_address.
     */
    private static String resolveClientIp(HttpServletRequest req) {
        String xff = req.getHeader("X-Forwarded-For");
        String ip;
        if (xff != null && !xff.isBlank()) {
            int comma = xff.indexOf(',');
            ip = (comma >= 0 ? xff.substring(0, comma) : xff).trim();
        } else {
            ip = req.getRemoteAddr();
        }
        if (ip == null) return null;
        return ip.length() > 45 ? ip.substring(0, 45) : ip;
    }
}
