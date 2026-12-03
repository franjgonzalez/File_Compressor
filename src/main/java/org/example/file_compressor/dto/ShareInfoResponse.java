package org.example.file_compressor.dto;

import java.time.Instant;

/**
 * Metadatos públicos de un envío para la página de descarga (sin listar ficheros).
 */
public record ShareInfoResponse(
        String id,
        String filename,
        long sizeBytes,
        Instant expiresAt,
        boolean passwordRequired,
        String shareMode,
        int maxDownloadsPerPerson
) {
}
