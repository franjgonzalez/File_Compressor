package org.example.file_compressor.exception;

/**
 * La subida no cumple las reglas (lista vacía, fichero vacío, nombre de entrada o de ZIP inválido).
 * HTTP 400 en {@link GlobalExceptionHandler}.
 */
public class InvalidUploadException extends RuntimeException {

    public InvalidUploadException(String message) {
        super(message);
    }
}
