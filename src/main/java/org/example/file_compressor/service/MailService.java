package org.example.file_compressor.service;

import org.springframework.beans.factory.annotation.Value;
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
            @Value("${app.mail.from:noreply@localhost}") String from) {
        this.mailSender = mailSender;
        this.enabled = enabled;
        this.from = from;
    }

    public boolean enabled() {
        return enabled;
    }

    /**
     * Envía el enlace personalizado al destinatario. Si el correo está desactivado, no-op.
     */
    public void sendTransferLink(String to, String filename, String shareUrl, String expiresAt) {
        if (!enabled) {
            return;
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
        mailSender.send(message);
    }
}
