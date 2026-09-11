package org.example.file_compressor.dto;

/**
 * Una entrada de un ZIP (fichero, no directorio).
 *
 * @param name      nombre dentro del archivo
 * @param sizeBytes tamaño descomprimido; {@code 0} si el ZIP no lo declara
 */
public record ArchiveEntry(String name, long sizeBytes) {
}
