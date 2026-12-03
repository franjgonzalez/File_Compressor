package org.example.file_compressor.service;

import org.example.file_compressor.exception.InvalidUploadException;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.mail.MailException;
import org.springframework.mail.SimpleMailMessage;
import org.springframework.mail.javamail.JavaMailSender;
import org.springframework.stereotype.Service;

/**
 * Envío de enlaces por SMTP. Si {@code app.mail.enabled=false} no envía
 * (útil en tests y en local sin servidor de correo).
 */
@Service
public class MailService {

    private final JavaMailSender mailSender;
    private final boolean enabled;
    private final String from;

    public MailService(
            JavaMailSender mailSender,
            @Value("${app.mail.enabled:false}") boolean enabled,
            @Value("${app.mail.from:}") String from) {
        this.mailSender = mailSender;
        this.enabled = enabled;
        this.from = from == null ? "" : from.trim();
    }

    public boolean enabled() {
        return enabled;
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
        SimpleMailMessage message = new SimpleMailMessage();
        message.setFrom(from);
        message.setTo(to);
        message.setSubject("Te han compartido «" + filename + "»");
        message.setText("""
                Te han enviado el archivo «%s».

                Ábrelo aquí (enlace personal):
                %s

                Caduca: %s

                Si no esperabas este mensaje, ignóralo.
                """.formatted(filename, shareUrl, expiresAt));
        try {
            mailSender.send(message);
        } catch (MailException ex) {
            throw new InvalidUploadException(
                    "No se pudo enviar el correo. Revisa usuario, SMTP key y remitente en Brevo.");
        }
    }
}
