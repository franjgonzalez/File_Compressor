package org.example.file_compressor.dto;

import java.util.List;

/**
 * Listado de ZIP aún vigentes.
 *
 * @param items ordenados del más reciente al más antiguo
 */
public record ArchiveListResponse(List<CompressResponse> items) {
}
