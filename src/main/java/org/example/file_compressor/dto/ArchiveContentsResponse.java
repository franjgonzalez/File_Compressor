package org.example.file_compressor.dto;

import java.util.List;

/**
 * Contenido de un ZIP vigente.
 *
 * @param id       identificador del archivo
 * @param filename nombre de descarga
 * @param entries  ficheros del ZIP, en el orden en que se empaquetaron
 */
public record ArchiveContentsResponse(String id, String filename, List<ArchiveEntry> entries) {
}
