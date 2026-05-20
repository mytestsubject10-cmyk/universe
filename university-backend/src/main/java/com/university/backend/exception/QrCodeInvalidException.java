package com.university.backend.exception;

/**
 * Thrown when a QR token doesn't exist (typo, wrong session, never issued).
 * Mapped to HTTP 400 by GlobalExceptionHandler.
 */
public class QrCodeInvalidException extends RuntimeException {
    public QrCodeInvalidException(String message) {
        super(message);
    }
}
