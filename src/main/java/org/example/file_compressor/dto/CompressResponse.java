package org.example.file_compressor.dto;

import java.time.Instant;

/**
 * Metadatos de un ZIP: respuesta de compress, de listado y fichero {@code {id}.json} en disco.
 *
 * @param id         UUID del archivo
 * @param filename   nombre de descarga
 * @param sizeBytes  tamaño del ZIP
 * @param createdAt  instante de creación (UTC)
 * @param expiresAt  a partir de este instante el ZIP deja de ser descargable
 */
public record CompressResponse(
        String id,
        String filename,
        long sizeBytes,
        Instant createdAt,
        Instant expiresAt
) {
}
