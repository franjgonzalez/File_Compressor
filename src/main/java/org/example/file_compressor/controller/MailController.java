package org.example.file_compressor.controller;

import org.example.file_compressor.service.MailService;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.Map;

/**
 * Estado público del correo: la UI desactiva «Enviar por correo» si SMTP no está listo.
 */
@RestController
@RequestMapping("/api/mail")
public class MailController {

    private final MailService mailService;

    public MailController(MailService mailService) {
        this.mailService = mailService;
    }

    @GetMapping("/status")
    public Map<String, Boolean> status() {
        return Map.of("enabled", mailService.enabled());
    }
}
