package org.example.file_compressor.controller;

import org.springframework.stereotype.Controller;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;

/**
 * Enlace público de descarga. Sirve siempre {@code download.html}; el estado del
 * envío (vigente, caducado o inexistente) lo resuelve la página con el API.
 */
@Controller
public class ShareController {

    @GetMapping("/d/{id}")
    public String downloadPage(@PathVariable String id) {
        return "forward:/download.html";
    }
}
