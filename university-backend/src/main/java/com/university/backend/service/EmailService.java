package com.university.backend.service;

import jakarta.annotation.PostConstruct;
import jakarta.mail.MessagingException;
import jakarta.mail.internet.MimeMessage;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.mail.MailException;
import org.springframework.mail.SimpleMailMessage;
import org.springframework.mail.javamail.JavaMailSender;
import org.springframework.mail.javamail.MimeMessageHelper;
import org.springframework.stereotype.Service;

/**
 * Sends transactional emails. If MAIL_USERNAME is blank in the environment
 * (the default for fresh installs) we don't even try to talk to an SMTP
 * server — we just log what we *would* have sent. That way the password
 * reset flow still works end-to-end during development without forcing
 * every developer to configure Gmail.
 *
 * IMPORTANT: This service deliberately does NOT swallow SMTP errors. If
 * Gmail rejects credentials, refuses to relay, or anything else, the
 * exception propagates up so the caller knows something failed. Logs
 * are verbose by design — when "the email never arrived" is the bug,
 * silent error handling is worse than too much output.
 */
@Service
public class EmailService {

    private static final Logger log = LoggerFactory.getLogger(EmailService.class);

    private final JavaMailSender mailSender;
    private final String fromAddress;
    private final String configuredUsername;

    public EmailService(JavaMailSender mailSender,
                        @Value("${app.mail.from:no-reply@localhost}") String fromAddress,
                        @Value("${spring.mail.username:}") String configuredUsername) {
        this.mailSender         = mailSender;
        this.fromAddress        = fromAddress;
        this.configuredUsername = configuredUsername;
    }

    @PostConstruct
    void announceMode() {
        if (isConfigured()) {
            log.info("[email] SMTP configured - will attempt to send from {} (auth user: {})",
                    fromAddress, configuredUsername);
            log.info("[email] NOTE: 'configured' only means the username is set. "
                    + "Authentication is verified on the first send attempt.");
        } else {
            log.info("[email] SMTP NOT configured (MAIL_USERNAME is blank). "
                    + "Reset links will be printed to the console instead.");
        }
    }

    public boolean isConfigured() {
        return configuredUsername != null && !configuredUsername.isBlank();
    }

    /**
     * Send a plain-text email. Throws on SMTP failure so the caller can
     * surface the error to the user instead of silently pretending it worked.
     */
    public void sendPlainText(String to, String subject, String body) {
        if (!isConfigured()) {
            logToConsole(to, subject, body);
            return;
        }
        log.info("[email] sending plain text -> {} (subject: {})", to, subject);
        SimpleMailMessage msg = new SimpleMailMessage();
        msg.setFrom(fromAddress);
        msg.setTo(to);
        msg.setSubject(subject);
        msg.setText(body);
        try {
            mailSender.send(msg);
            log.info("[email] OK - accepted by SMTP server: {}", to);
        } catch (MailException e) {
            // Verbose logging so the actual cause is visible. Most common
            // case is MailAuthenticationException ("Username and Password not
            // accepted") meaning the App Password is wrong or the account
            // doesn't have 2FA enabled.
            log.error("[email] FAIL - send failed to {}: {} - {}",
                    to, e.getClass().getName(), e.getMessage(), e);
            throw e; // re-throw so controller can return a real error to user
        }
    }

    /**
     * Send a multipart email: HTML for clients that render it, plain-text
     * fallback for those that don't (and for spam scoring). Throws on SMTP
     * failure - does not silently swallow errors.
     */
    public void sendHtml(String to, String subject, String htmlBody, String plainTextFallback) {
        if (!isConfigured()) {
            logToConsole(to, subject, plainTextFallback);
            return;
        }
        log.info("[email] sending HTML -> {} (subject: {})", to, subject);
        try {
            MimeMessage mime    = mailSender.createMimeMessage();
            MimeMessageHelper helper = new MimeMessageHelper(mime, true, "UTF-8");
            helper.setFrom(fromAddress);
            helper.setTo(to);
            helper.setSubject(subject);
            // Order matters: setText(plain, html) - clients pick whichever they prefer.
            helper.setText(plainTextFallback, htmlBody);
            mailSender.send(mime);
            log.info("[email] OK - accepted by SMTP server: {}", to);
        } catch (MessagingException e) {
            // Constructing the MIME message failed (rare - usually our bug,
            // not Gmail's). Fall back to plain-text path so the user still
            // gets the reset link.
            log.warn("[email] FAIL - MIME build failed ({}) - falling back to plain text",
                    e.getMessage());
            sendPlainText(to, subject, plainTextFallback);
        } catch (MailException e) {
            // SMTP-layer failure - auth rejected, server unreachable, relay
            // denied, etc. This is what shows up when the App Password is
            // wrong, when 2FA isn't enabled, or when Gmail refuses for any
            // other reason.
            log.error("[email] FAIL - send failed to {}: {} - {}",
                    to, e.getClass().getName(), e.getMessage(), e);
            throw e;
        }
    }

    private void logToConsole(String to, String subject, String body) {
        System.out.println("\n======================================================");
        System.out.println("[email] (dev mode - no SMTP configured)");
        System.out.println("  To:      " + to);
        System.out.println("  Subject: " + subject);
        System.out.println("  Body:");
        for (String line : body.split("\n")) {
            System.out.println("    " + line);
        }
        System.out.println("======================================================\n");
    }
}
