package org.example.file_compressor.dto;

/**
 * Cuerpo JSON de error. Un solo campo para que UI y curl muestren el mismo mensaje.
 *
 * @param error texto pensado para el usuario (en español)
 */
public record ErrorResponse(String error) {
}
