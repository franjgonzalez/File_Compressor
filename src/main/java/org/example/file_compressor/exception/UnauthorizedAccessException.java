package org.example.file_compressor.exception;

/**
 * Contraseña incorrecta o ausente cuando el envío la exige.
 */
public class UnauthorizedAccessException extends RuntimeException {

    public UnauthorizedAccessException(String message) {
        super(message);
    }
}
