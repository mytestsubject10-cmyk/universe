package com.university.backend.service;

import jakarta.annotation.PostConstruct;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.Base64;

/**
 * Signs and verifies short-lived URLs for /uploads/** files.
 *
 * Why this exists:
 *   The frontend stores the JWT in localStorage and adds it to API requests
 *   via an Authorization header. Plain <img src="/uploads/..."> and
 *   <a href="/uploads/..."> downloads, however, are made directly by the
 *   browser with no header, so they can't carry the JWT. Two ways to fix
 *   that: change every site of file access in the frontend to use fetch()
 *   plus blob URLs, or sign the URL so the file controller can authorize
 *   the request from the URL itself. We do the latter — far less frontend
 *   churn, and short expiries keep the leak window tiny.
 *
 * Token shape:
 *   ?sig={base64url(HMAC-SHA256(secret, "{userId}|{exp}|{path}"))}
 *   &sigExp={exp epoch ms}
 *   &sigU={userId}
 *
 * The token binds the URL, the user, and an expiry into one signature, so
 * a leaked token can't be replayed against a different file or user, and
 * stops working a few minutes later anyway.
 *
 * Note on key derivation:
 *   Reuses the JWT secret with a domain-separation label so the same byte
 *   string isn't used directly across two protocols. This is the standard
 *   HKDF-like trick — different label, different key.
 */
@Service
public class SignedUrlService {

    /** Default validity window. Long enough for image rendering and PDF
     *  preview, short enough that a stolen URL is useless tomorrow. */
    private static final long DEFAULT_TTL_MS = 10L * 60 * 1000; // 10 minutes

    private static final String DOMAIN_LABEL = "file-url-signing-v1";

    @Value("${jwt.secret}")
    private String secret;

    private byte[] derivedKey;

    @PostConstruct
    void init() throws NoSuchAlgorithmException {
        // Domain-separate the file-signing key from the JWT key. Different
        // label means a JWT byte string can never accidentally collide with
        // a file-URL signature, even though both are derived from the same
        // root secret.
        MessageDigest md = MessageDigest.getInstance("SHA-256");
        md.update(DOMAIN_LABEL.getBytes(StandardCharsets.UTF_8));
        md.update((byte) 0); // separator
        md.update(secret.getBytes(StandardCharsets.UTF_8));
        this.derivedKey = md.digest();
    }

    /**
     * Return a signed version of the given upload URL, valid for {@link
     * #DEFAULT_TTL_MS} milliseconds.
     */
    public String sign(String storedUrl, Integer userId) {
        return sign(storedUrl, userId, DEFAULT_TTL_MS);
    }

    public String sign(String storedUrl, Integer userId, long ttlMs) {
        if (storedUrl == null || userId == null) return storedUrl;
        long exp = System.currentTimeMillis() + ttlMs;
        String sig = hmac(payload(storedUrl, userId, exp));
        char sep = storedUrl.contains("?") ? '&' : '?';
        return storedUrl + sep + "sig=" + sig + "&sigExp=" + exp + "&sigU=" + userId;
    }

    /**
     * Verify a signature for the given path. The path is the stored URL
     * shape ("/uploads/...") WITHOUT the query string — callers strip the
     * query before passing it in.
     *
     * Returns the user id that signed the URL, or null if the signature is
     * missing, malformed, expired, or wrong. The caller decides whether
     * "any signing user" is good enough (typical) or whether it must match
     * the currently authenticated user.
     */
    public Integer verify(String storedUrl, String sig, String sigExpStr, String sigUserStr) {
        if (sig == null || sigExpStr == null || sigUserStr == null) return null;
        long exp;
        int userId;
        try {
            exp = Long.parseLong(sigExpStr);
            userId = Integer.parseInt(sigUserStr);
        } catch (NumberFormatException e) {
            return null;
        }
        if (exp < System.currentTimeMillis()) return null;
        String expected = hmac(payload(storedUrl, userId, exp));
        // Constant-time comparison so we don't leak signature bytes via
        // response timing.
        if (!constantTimeEquals(expected, sig)) return null;
        return userId;
    }

    // ─── internals ─────────────────────────────────────────────────────

    private String payload(String url, Integer userId, long exp) {
        return userId + "|" + exp + "|" + url;
    }

    private String hmac(String data) {
        try {
            Mac mac = Mac.getInstance("HmacSHA256");
            mac.init(new SecretKeySpec(derivedKey, "HmacSHA256"));
            byte[] raw = mac.doFinal(data.getBytes(StandardCharsets.UTF_8));
            return Base64.getUrlEncoder().withoutPadding().encodeToString(raw);
        } catch (Exception e) {
            // HmacSHA256 is required by every JVM. If this throws, the
            // platform is broken and there's nothing useful to do here.
            throw new IllegalStateException("HMAC failure", e);
        }
    }

    private static boolean constantTimeEquals(String a, String b) {
        if (a == null || b == null) return false;
        byte[] ab = a.getBytes(StandardCharsets.UTF_8);
        byte[] bb = b.getBytes(StandardCharsets.UTF_8);
        if (ab.length != bb.length) return false;
        int diff = 0;
        for (int i = 0; i < ab.length; i++) diff |= ab[i] ^ bb[i];
        return diff == 0;
    }
}
