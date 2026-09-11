package org.example.file_compressor.dto;

import java.time.Instant;

/**
 * Metadatos de un ZIP: respuesta de compress, elemento de listado y esquema del sidecar en disco.
 *
 * @param id         UUID; clave de descarga, contenido y borrado
 * @param filename   nombre que verá el usuario al descargar; en disco el fichero es {@code id.zip}
 * @param sizeBytes  tamaño del ZIP en disco
 * @param createdAt  instante de creación (UTC)
 * @param expiresAt  a partir de este instante el ZIP deja de ser descargable (410)
 */
public record CompressResponse(
        String id,
        String filename,
        long sizeBytes,
        Instant createdAt,
        Instant expiresAt
) {
}
