package org.example.file_compressor.dto;

import java.time.Instant;

/**
 * Respuesta 201 de compress: los metadatos públicos de {@link CompressResponse} más el
 * token de propietario. Es la única vez que el token sale del servidor; en disco solo
 * queda su hash.
 *
 * @param ownerToken secreto que autoriza {@code DELETE} en la cabecera {@code X-Owner-Token}
 */
public record CreatedTransferResponse(
        String id,
        String filename,
        long sizeBytes,
        Instant createdAt,
        Instant expiresAt,
        String ownerToken
) {

    public static CreatedTransferResponse of(CompressResponse metadata, String ownerToken) {
        return new CreatedTransferResponse(
                metadata.id(),
                metadata.filename(),
                metadata.sizeBytes(),
                metadata.createdAt(),
                metadata.expiresAt(),
                ownerToken);
    }
}
