package org.example.file_compressor.exception;

/**
 * La subida no cumple las reglas de negocio (vacío, sin nombre, lista vacía).
 * Se traduce en HTTP 400 en {@link GlobalExceptionHandler}.
 */
public class InvalidUploadException extends RuntimeException {

    public InvalidUploadException(String message) {
        super(message);
    }
}
