package org.example.file_compressor.dto;

/**
 * Cuerpo JSON de {@code POST /api/files/compress}.
 *
 * @param id        UUID del ZIP en disco; usar en {@code GET /api/files/{id}}
 * @param filename  nombre del fichero ({@code {id}.zip})
 * @param sizeBytes tamaño del ZIP ya escrito
 */
public record CompressResponse(String id, String filename, long sizeBytes) {
}
