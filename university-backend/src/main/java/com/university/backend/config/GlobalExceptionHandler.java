package com.university.backend.config;

import com.university.backend.exception.QrCodeExpiredException;
import com.university.backend.exception.QrCodeInvalidException;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.*;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.authentication.*;
import org.springframework.web.bind.MethodArgumentNotValidException;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.multipart.MaxUploadSizeExceededException;

import java.time.Duration;
import java.time.LocalDateTime;
import java.util.*;

@RestControllerAdvice
public class GlobalExceptionHandler {

    private static final Logger log = LoggerFactory.getLogger(GlobalExceptionHandler.class);

    /** Validation errors — 400 */
    @ExceptionHandler(MethodArgumentNotValidException.class)
    public ResponseEntity<Map<String, Object>> handleValidation(MethodArgumentNotValidException ex) {
        List<String> errors = ex.getBindingResult().getFieldErrors()
            .stream()
            .map(fe -> fe.getField() + ": " + fe.getDefaultMessage())
            .toList();
        return ResponseEntity.badRequest().body(Map.of("errors", errors));
    }

    /** Bad credentials — 401 */
    @ExceptionHandler({ BadCredentialsException.class, DisabledException.class })
    public ResponseEntity<Map<String, String>> handleAuth(RuntimeException ex) {
        return ResponseEntity.status(HttpStatus.UNAUTHORIZED)
            .body(Map.of("error", "Invalid credentials or account is disabled."));
    }

    /** Access denied — 403 */
    @ExceptionHandler(AccessDeniedException.class)
    public ResponseEntity<Map<String, String>> handleForbidden(AccessDeniedException ex) {
        return ResponseEntity.status(HttpStatus.FORBIDDEN)
            .body(Map.of("error", "You do not have permission to access this resource."));
    }

    /**
     * Multipart upload exceeded the servlet's max-file-size (set in
     * application.properties). Spring throws this BEFORE the controller
     * runs, so per-feature size checks never get a chance to give a nicer
     * message — without this handler, the client gets a generic 500. We
     * return 413 (Payload Too Large) with a stable JSON shape so the
     * frontend's existing {error} parsing surfaces the right message.
     */
    @ExceptionHandler(MaxUploadSizeExceededException.class)
    public ResponseEntity<Map<String, String>> handleMaxUploadSize(MaxUploadSizeExceededException ex) {
        return ResponseEntity.status(HttpStatus.PAYLOAD_TOO_LARGE)
            .body(Map.of("error", "File too large. The maximum allowed upload size is 50 MB."));
    }

    /**
     * QR code expired — 410 Gone.
     *
     * Returns a structured payload the frontend can use for a richer modal
     * (we surface the expiry timestamp and an integer minutes_ago so the
     * client doesn't have to re-derive it from server-formatted text):
     *
     *   { error, expired_at, seconds_ago, minutes_ago }
     *
     * The `error` string is already user-ready: "This QR expired 4 minutes ago."
     */
    @ExceptionHandler(QrCodeExpiredException.class)
    public ResponseEntity<Map<String, Object>> handleQrExpired(QrCodeExpiredException ex) {
        LocalDateTime expiredAt = ex.getExpiredAt();
        long secondsAgo = expiredAt == null ? 0
                : Math.max(0, Duration.between(expiredAt, LocalDateTime.now()).getSeconds());
        long minutesAgo = secondsAgo / 60;

        // Human-friendly message. Sub-minute case prints "less than a minute".
        String message;
        if (expiredAt == null) {
            message = "This QR has no expiry set. Ask your teacher to refresh it.";
        } else if (secondsAgo < 60) {
            message = "This QR expired less than a minute ago. Ask your teacher to refresh it.";
        } else if (minutesAgo == 1) {
            message = "This QR expired 1 minute ago. Ask your teacher to refresh it.";
        } else if (minutesAgo < 60) {
            message = "This QR expired " + minutesAgo + " minutes ago. Ask your teacher to refresh it.";
        } else {
            long hours = minutesAgo / 60;
            message = "This QR expired " + hours + (hours == 1 ? " hour" : " hours")
                    + " ago. Ask your teacher to refresh it.";
        }

        Map<String, Object> body = new LinkedHashMap<>();
        body.put("error",        message);
        body.put("code",         "QR_EXPIRED");
        body.put("expired_at",   expiredAt);
        body.put("seconds_ago",  secondsAgo);
        body.put("minutes_ago",  minutesAgo);
        return ResponseEntity.status(HttpStatus.GONE).body(body);
    }

    /** QR token didn't match any session — 400 */
    @ExceptionHandler(QrCodeInvalidException.class)
    public ResponseEntity<Map<String, Object>> handleQrInvalid(QrCodeInvalidException ex) {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("error", ex.getMessage());
        body.put("code",  "QR_INVALID");
        return ResponseEntity.badRequest().body(body);
    }

    /** Business logic errors — 400 (explicit RuntimeException thrown intentionally) */
    @ExceptionHandler(IllegalArgumentException.class)
    public ResponseEntity<Map<String, String>> handleBusiness(IllegalArgumentException ex) {
        return ResponseEntity.badRequest().body(Map.of("error", ex.getMessage()));
    }

    /** Catch-all for RuntimeException — 500 not 400 */
    @ExceptionHandler(RuntimeException.class)
    public ResponseEntity<Map<String, String>> handleRuntime(RuntimeException ex) {
        // Log full stack trace server-side
        log.error("Unhandled runtime exception", ex);
        return ResponseEntity.status(HttpStatus.INTERNAL_SERVER_ERROR)
            .body(Map.of("error", "An unexpected error occurred. Please try again."));
    }
}
