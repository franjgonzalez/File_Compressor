package org.example.file_compressor.dto;

import java.time.Instant;

/**
 * Respuesta 201 de compress: metadatos públicos, token de propietario y resumen del envío.
 * El token de propietario solo sale aquí; en disco queda su hash.
 */
public record CreatedTransferResponse(
        String id,
        String filename,
        long sizeBytes,
        Instant createdAt,
        Instant expiresAt,
        String ownerToken,
        String shareMode,
        boolean passwordProtected,
        int maxDownloadsPerPerson,
        int emailsSent
) {

    public static CreatedTransferResponse of(
            CompressResponse metadata,
            String ownerToken,
            String shareMode,
            boolean passwordProtected,
            int maxDownloadsPerPerson,
            int emailsSent) {
        return new CreatedTransferResponse(
                metadata.id(),
                metadata.filename(),
                metadata.sizeBytes(),
                metadata.createdAt(),
                metadata.expiresAt(),
                ownerToken,
                shareMode,
                passwordProtected,
                maxDownloadsPerPerson,
                emailsSent);
    }
}
