package com.university.backend.exception;

import java.time.LocalDateTime;

/**
 * Thrown when a student scans a QR token whose qr_expiry timestamp has
 * already passed. Carries the expiry instant so the controller / global
 * handler can render a human-friendly message such as
 *   "This QR expired 4 minutes ago."
 *
 * Mapped to HTTP 410 (Gone) by GlobalExceptionHandler — the resource
 * existed but is no longer available.
 */
public class QrCodeExpiredException extends RuntimeException {

    private final LocalDateTime expiredAt;

    public QrCodeExpiredException(LocalDateTime expiredAt) {
        super("QR code expired");
        this.expiredAt = expiredAt;
    }

    public LocalDateTime getExpiredAt() {
        return expiredAt;
    }
}
