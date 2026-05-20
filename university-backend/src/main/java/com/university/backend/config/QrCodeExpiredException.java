package com.university.backend.config;

import java.time.LocalDateTime;

/**
 * Thrown when a student scans a QR token whose qr_expiry timestamp has
 * already passed. Mapped to HTTP 410 (Gone) by GlobalExceptionHandler.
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
