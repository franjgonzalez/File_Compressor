package org.example.file_compressor.controller;

import org.example.file_compressor.service.MailService;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.LinkedHashMap;
import java.util.Map;

/**
 * Estado público del correo: la UI desactiva «Enviar por correo» si SMTP/API no está listo.
 * Incluye pistas de configuración (sin secretos) para depurar Render/Brevo.
 */
@RestController
@RequestMapping("/api/mail")
public class MailController {

    private final MailService mailService;

    public MailController(MailService mailService) {
        this.mailService = mailService;
    }

    @GetMapping("/status")
    public Map<String, Object> status() {
        String from = mailService.fromAddress() == null ? "" : mailService.fromAddress();
        String username = mailService.smtpUsername() == null ? "" : mailService.smtpUsername();
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("enabled", mailService.enabled());
        body.put("transport", mailService.transport());
        body.put("fromConfigured", !from.isBlank());
        body.put("from", from.isBlank() ? null : from);
        body.put("apiKeyConfigured", mailService.apiKeyConfigured());
        body.put("smtpUsernameConfigured", !username.isBlank());
        body.put("smtpUsername", username.isBlank() ? null : username);
        body.put("smtpUsernameLooksLikeBrevo", mailService.smtpUsernameLooksLikeBrevo());
        body.put("smtpPasswordSet", mailService.smtpPasswordSet());
        return body;
    }
}
