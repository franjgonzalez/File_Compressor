package org.example.file_compressor.dto;

import java.util.List;

/**
 * Opciones de compartición al comprimir.
 *
 * @param shareMode              {@code link} o {@code email}
 * @param password               contraseña en claro; vacía o nula → sin contraseña
 * @param maxDownloadsPerPerson  tope de descargas por destinatario
 * @param emails                 destinatarios si {@code shareMode} es {@code email}
 */
public record TransferShareOptions(
        String shareMode,
        String password,
        int maxDownloadsPerPerson,
        List<String> emails
) {
}
