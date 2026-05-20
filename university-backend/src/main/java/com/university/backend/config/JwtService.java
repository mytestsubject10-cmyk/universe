package com.university.backend.config;

import io.jsonwebtoken.*;
import io.jsonwebtoken.security.Keys;
import jakarta.annotation.PostConstruct;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.security.core.userdetails.UserDetails;
import org.springframework.stereotype.Service;

import javax.crypto.SecretKey;
import java.nio.charset.StandardCharsets;
import java.util.Date;
import java.util.Map;

@Service
public class JwtService {

    @Value("${jwt.secret}")
    private String secret;

    @Value("${jwt.expiration-ms:86400000}")          // 24 h default
    private long fullTtlMs;

    @Value("${jwt.pending-expiration-ms:300000}")    // 5 min default
    private long pendingTtlMs;

    private SecretKey signingKey;

    /**
     * Validate and cache the signing key on startup. Refuses to start if the
     * secret is too short for HS256 (HMAC-SHA-256 needs ≥ 256 bits / 32 bytes).
     */
    @PostConstruct
    void init() {
        if (secret == null || secret.isBlank()) {
            throw new IllegalStateException(
                "jwt.secret is not set. Configure JWT_SECRET (≥ 32 bytes).");
        }
        byte[] bytes = secret.getBytes(StandardCharsets.UTF_8);
        if (bytes.length < 32) {
            throw new IllegalStateException(
                "jwt.secret is too short (" + bytes.length + " bytes). " +
                "HS256 requires at least 32 bytes (256 bits).");
        }
        this.signingKey = Keys.hmacShaKeyFor(bytes);
    }

    /** Full access token. */
    public String generateToken(UserDetails userDetails, String role) {
        return buildToken(userDetails.getUsername(), role, false, fullTtlMs);
    }

    /** Short-lived pending token for step-2 student auth. */
    public String generatePendingToken(UserDetails userDetails, String role) {
        return buildToken(userDetails.getUsername(), role, true, pendingTtlMs);
    }

    private String buildToken(String username, String role, boolean pending, long ttl) {
        return Jwts.builder()
            .subject(username)
            .claims(Map.of("role", role, "pending", pending))
            .issuedAt(new Date())
            .expiration(new Date(System.currentTimeMillis() + ttl))
            .signWith(signingKey)
            .compact();
    }

    public String extractUsername(String token) {
        try {
            return parser().parseSignedClaims(token).getPayload().getSubject();
        } catch (JwtException e) { return null; }
    }

    public String extractRole(String token) {
        try {
            return (String) parser().parseSignedClaims(token).getPayload().get("role");
        } catch (JwtException e) { return null; }
    }

    public boolean isPendingToken(String token) {
        try {
            Object pending = parser().parseSignedClaims(token).getPayload().get("pending");
            return Boolean.TRUE.equals(pending);
        } catch (JwtException e) { return false; }
    }

    /**
     * A token is valid only if:
     *  - signature parses
     *  - subject matches the supplied UserDetails
     *  - it is NOT a pending (step-1) token
     *  - it has not expired
     *  - the user account is still enabled and not locked (deleted)
     */
    public boolean isTokenValid(String token, UserDetails userDetails) {
        try {
            Claims claims = parser().parseSignedClaims(token).getPayload();
            if (Boolean.TRUE.equals(claims.get("pending")))                 return false;
            if (!claims.getSubject().equals(userDetails.getUsername()))     return false;
            if (!claims.getExpiration().after(new Date()))                  return false;
            if (!userDetails.isEnabled() || !userDetails.isAccountNonLocked()) return false;
            return true;
        } catch (JwtException e) { return false; }
    }

    private JwtParser parser() {
        return Jwts.parser().verifyWith(signingKey).build();
    }
}