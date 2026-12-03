package org.example.file_compressor.service;

import org.example.file_compressor.exception.InvalidUploadException;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.mail.MailException;
import org.springframework.mail.javamail.JavaMailSender;
import org.springframework.mail.javamail.MimeMessageHelper;
import org.springframework.stereotype.Service;

import jakarta.mail.internet.MimeMessage;

/**
 * Envío de enlaces por SMTP. Si {@code app.mail.enabled=false} no envía
 * (útil en tests y en local sin servidor de correo).
 * <p>
 * En Brevo el usuario SMTP es el login {@code …@smtp-brevo.com}, no el Gmail del remitente.
 */
@Service
public class MailService {

    private static final Logger log = LoggerFactory.getLogger(MailService.class);

    private final JavaMailSender mailSender;
    private final boolean enabled;
    private final String from;
    private final String smtpUsername;
    private final boolean smtpPasswordSet;

    public MailService(
            JavaMailSender mailSender,
            @Value("${app.mail.enabled:false}") boolean enabled,
            @Value("${app.mail.from:}") String from,
            @Value("${spring.mail.username:}") String smtpUsername,
            @Value("${spring.mail.password:}") String smtpPassword) {
        this.mailSender = mailSender;
        this.enabled = enabled;
        this.from = from == null ? "" : from.trim();
        this.smtpUsername = smtpUsername == null ? "" : smtpUsername.trim();
        this.smtpPasswordSet = smtpPassword != null && !smtpPassword.isBlank();
    }

    public boolean enabled() {
        return enabled;
    }

    /** Remitente configurado (APP_MAIL_FROM). Vacío si falta. */
    public String fromAddress() {
        return from;
    }

    /** Login SMTP (sin secretos). Vacío si falta. */
    public String smtpUsername() {
        return smtpUsername;
    }

    public boolean smtpPasswordSet() {
        return smtpPasswordSet;
    }

    /** true si el usuario parece el login de Brevo (…@smtp-brevo.com), no un Gmail. */
    public boolean smtpUsernameLooksLikeBrevo() {
        return smtpUsername.toLowerCase().endsWith("@smtp-brevo.com");
    }

    /**
     * Envía el enlace personalizado al destinatario. Si el correo está desactivado, no-op.
     * Fallos de SMTP → {@link InvalidUploadException} (400) con mensaje usable en la UI.
     */
    public void sendTransferLink(String to, String filename, String shareUrl, String expiresAt) {
        if (!enabled) {
            return;
        }
        if (from.isBlank()) {
            throw new InvalidUploadException(
                    "Falta APP_MAIL_FROM: configura el remitente verificado en Brevo.");
        }
        try {
            MimeMessage mime = mailSender.createMimeMessage();
            MimeMessageHelper helper = new MimeMessageHelper(mime, "UTF-8");
            helper.setFrom(from);
            helper.setTo(to);
            helper.setSubject("Te han compartido «" + filename + "»");
            helper.setText("""
                    Te han enviado el archivo «%s».

                    Ábrelo aquí (enlace personal):
                    %s

                    Caduca: %s

                    Si no esperabas este mensaje, ignóralo.
                    """.formatted(filename, shareUrl, expiresAt));
            mailSender.send(mime);
        } catch (MailException | jakarta.mail.MessagingException ex) {
            Throwable root = rootCause(ex);
            log.warn("Fallo SMTP al enviar a {}: {}", to, root.getMessage());
            throw new InvalidUploadException(userFacingMailError(root));
        }
    }

    private static Throwable rootCause(Throwable ex) {
        Throwable current = ex;
        while (current.getCause() != null && current.getCause() != current) {
            current = current.getCause();
        }
        return current;
    }

    private static String userFacingMailError(Throwable root) {
        String detail = root.getMessage() == null ? "" : root.getMessage();
        String lower = detail.toLowerCase();
        if (lower.contains("authentication") || lower.contains("535") || lower.contains("username")) {
            return "Brevo rechazó el login SMTP. En Render, SPRING_MAIL_USERNAME debe ser "
                    + "el login …@smtp-brevo.com (no tu Gmail) y SPRING_MAIL_PASSWORD la SMTP key.";
        }
        if (lower.contains("sender") || lower.contains("from") || lower.contains("553")) {
            return "Brevo rechazó el remitente. APP_MAIL_FROM debe ser un remitente verificado "
                    + "(el mismo que en Remitentes de Brevo).";
        }
        if (lower.contains("timed out") || lower.contains("timeout") || lower.contains("connect")) {
            return "No se pudo conectar con smtp-relay.brevo.com. Revisa host/puerto o inténtalo más tarde.";
        }
        return "No se pudo enviar el correo (" + shorten(detail) + "). "
                + "Revisa usuario …@smtp-brevo.com, SMTP key y APP_MAIL_FROM en Render.";
    }

    private static String shorten(String detail) {
        String cleaned = detail.replaceAll("[\\r\\n]+", " ").trim();
        return cleaned.length() > 120 ? cleaned.substring(0, 117) + "…" : cleaned;
    }
}
