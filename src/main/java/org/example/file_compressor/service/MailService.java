package org.example.file_compressor.service;

import org.example.file_compressor.exception.InvalidUploadException;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.MediaType;
import org.springframework.mail.MailException;
import org.springframework.mail.javamail.JavaMailSender;
import org.springframework.mail.javamail.MimeMessageHelper;
import org.springframework.stereotype.Service;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientException;
import org.springframework.web.client.RestClientResponseException;

import jakarta.mail.internet.MimeMessage;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Envío de enlaces por Brevo. Preferimos la API HTTP (HTTPS:443) porque el plan
 * free de Render bloquea SMTP saliente en 25/465/587.
 * <p>
 * Si hay {@code app.mail.api-key} → API. Si no, SMTP (útil en local).
 */
@Service
public class MailService {

    private static final Logger log = LoggerFactory.getLogger(MailService.class);
    private static final String BREVO_SEND_URL = "https://api.brevo.com/v3/smtp/email";

    private final JavaMailSender mailSender;
    private final RestClient restClient;
    private final boolean enabled;
    private final String from;
    private final String apiKey;
    private final String smtpUsername;
    private final boolean smtpPasswordSet;

    public MailService(
            JavaMailSender mailSender,
            @Value("${app.mail.enabled:false}") boolean enabled,
            @Value("${app.mail.from:}") String from,
            @Value("${app.mail.api-key:}") String apiKey,
            @Value("${spring.mail.username:}") String smtpUsername,
            @Value("${spring.mail.password:}") String smtpPassword) {
        this.mailSender = mailSender;
        this.restClient = RestClient.create();
        this.enabled = enabled;
        this.from = from == null ? "" : from.trim();
        this.apiKey = apiKey == null ? "" : apiKey.trim();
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

    public boolean apiKeyConfigured() {
        return !apiKey.isBlank();
    }

    /** true si el usuario parece el login de Brevo (…@smtp-brevo.com), no un Gmail. */
    public boolean smtpUsernameLooksLikeBrevo() {
        return smtpUsername.toLowerCase().endsWith("@smtp-brevo.com");
    }

    /**
     * Transporte efectivo: {@code brevo-api}, {@code smtp} o {@code none}.
     * En Render free hay que usar {@code brevo-api}.
     */
    public String transport() {
        if (apiKeyConfigured()) {
            return "brevo-api";
        }
        if (smtpPasswordSet) {
            return "smtp";
        }
        return "none";
    }

    /**
     * Envía el enlace personalizado al destinatario. Si el correo está desactivado, no-op.
     * Fallos → {@link InvalidUploadException} (400) con mensaje usable en la UI.
     */
    public void sendTransferLink(String to, String filename, String shareUrl, String expiresAt) {
        if (!enabled) {
            return;
        }
        if (from.isBlank()) {
            throw new InvalidUploadException(
                    "Falta APP_MAIL_FROM: configura el remitente verificado en Brevo.");
        }
        String subject = "Te han compartido «" + filename + "»";
        String text = """
                Te han enviado el archivo «%s».

                Ábrelo aquí (enlace personal):
                %s

                Caduca: %s

                Si no esperabas este mensaje, ignóralo.
                """.formatted(filename, shareUrl, expiresAt);

        if (apiKeyConfigured()) {
            sendViaBrevoApi(to, subject, text);
            return;
        }
        if (smtpPasswordSet) {
            sendViaSmtp(to, subject, text);
            return;
        }
        throw new InvalidUploadException(
                "Falta BREVO_API_KEY (recomendado en Render) o SPRING_MAIL_PASSWORD (SMTP en local).");
    }

    private void sendViaBrevoApi(String to, String subject, String text) {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("sender", Map.of("email", from));
        body.put("to", List.of(Map.of("email", to)));
        body.put("subject", subject);
        body.put("textContent", text);
        try {
            restClient.post()
                    .uri(BREVO_SEND_URL)
                    .contentType(MediaType.APPLICATION_JSON)
                    .header("api-key", apiKey)
                    .body(body)
                    .retrieve()
                    .toBodilessEntity();
        } catch (RestClientResponseException ex) {
            log.warn("Brevo API {} al enviar a {}: {}", ex.getStatusCode().value(), to, ex.getResponseBodyAsString());
            throw new InvalidUploadException(userFacingApiError(ex));
        } catch (RestClientException ex) {
            Throwable root = rootCause(ex);
            log.warn("Fallo de red Brevo API al enviar a {}: {}", to, root.getMessage());
            throw new InvalidUploadException(
                    "No se pudo contactar con la API de Brevo. Inténtalo más tarde.");
        }
    }

    private void sendViaSmtp(String to, String subject, String text) {
        try {
            MimeMessage mime = mailSender.createMimeMessage();
            MimeMessageHelper helper = new MimeMessageHelper(mime, "UTF-8");
            helper.setFrom(from);
            helper.setTo(to);
            helper.setSubject(subject);
            helper.setText(text);
            mailSender.send(mime);
        } catch (MailException | jakarta.mail.MessagingException ex) {
            Throwable root = rootCause(ex);
            log.warn("Fallo SMTP al enviar a {}: {}", to, root.getMessage());
            throw new InvalidUploadException(userFacingSmtpError(root));
        }
    }

    private static Throwable rootCause(Throwable ex) {
        Throwable current = ex;
        while (current.getCause() != null && current.getCause() != current) {
            current = current.getCause();
        }
        return current;
    }

    private static String userFacingApiError(RestClientResponseException ex) {
        int status = ex.getStatusCode().value();
        String body = ex.getResponseBodyAsString() == null ? "" : ex.getResponseBodyAsString();
        String lower = body.toLowerCase();
        if (status == 401 || status == 403 || lower.contains("unauthorized") || lower.contains("api-key")) {
            return "Brevo rechazó la API key. En Render pon BREVO_API_KEY (API key de Brevo, "
                    + "no la SMTP key) y reinicia el servicio.";
        }
        if (lower.contains("sender") || lower.contains("from") || status == 400) {
            return "Brevo rechazó el envío. Revisa APP_MAIL_FROM (remitente verificado) "
                    + "y la API key. Detalle: " + shorten(body);
        }
        return "No se pudo enviar el correo vía API Brevo (HTTP " + status + "). "
                + shorten(body);
    }

    private static String userFacingSmtpError(Throwable root) {
        String detail = root.getMessage() == null ? "" : root.getMessage();
        String lower = detail.toLowerCase();
        if (lower.contains("authentication") || lower.contains("535") || lower.contains("username")) {
            return "Brevo rechazó el login SMTP. En local, SPRING_MAIL_USERNAME debe ser "
                    + "el login …@smtp-brevo.com y SPRING_MAIL_PASSWORD la SMTP key.";
        }
        if (lower.contains("sender") || lower.contains("from") || lower.contains("553")) {
            return "Brevo rechazó el remitente. APP_MAIL_FROM debe ser un remitente verificado.";
        }
        if (lower.contains("timed out") || lower.contains("timeout") || lower.contains("connect")) {
            return "Render free bloquea SMTP (puertos 587/465). Configura BREVO_API_KEY "
                    + "(API key HTTP de Brevo) y vuelve a desplegar.";
        }
        return "No se pudo enviar el correo por SMTP (" + shorten(detail) + "). "
                + "En Render usa BREVO_API_KEY en lugar de SMTP.";
    }

    private static String shorten(String detail) {
        String cleaned = detail.replaceAll("[\\r\\n]+", " ").trim();
        return cleaned.length() > 120 ? cleaned.substring(0, 117) + "…" : cleaned;
    }
}
