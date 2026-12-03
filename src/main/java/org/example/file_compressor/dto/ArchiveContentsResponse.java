package org.example.file_compressor.dto;

import java.time.Instant;
import java.util.List;

/**
 * Contenido y metadatos públicos de un ZIP vigente (página de descarga y UI).
 *
 * @param id         identificador del archivo
 * @param filename   nombre de descarga
 * @param sizeBytes  tamaño del ZIP en disco
 * @param expiresAt  instante a partir del cual deja de ser descargable
 * @param entries    ficheros del ZIP, en el orden en que se empaquetaron
 */
public record ArchiveContentsResponse(
        String id,
        String filename,
        long sizeBytes,
        Instant expiresAt,
        List<ArchiveEntry> entries
) {
}
