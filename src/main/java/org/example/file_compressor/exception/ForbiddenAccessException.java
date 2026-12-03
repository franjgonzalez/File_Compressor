package org.example.file_compressor.exception;

/**
 * El destinatario no está autorizado (p. ej. correo no invitado en modo email).
 */
public class ForbiddenAccessException extends RuntimeException {

    public ForbiddenAccessException(String message) {
        super(message);
    }
}
