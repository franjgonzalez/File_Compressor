package org.example.file_compressor.exception;

/**
 * El ZIP existe pero su {@code expiresAt} ya pasó.
 * Se traduce en HTTP 410 en {@link GlobalExceptionHandler}.
 */
public class ArchiveExpiredException extends RuntimeException {

    public ArchiveExpiredException(String id) {
        super("El archivo comprimido ha caducado: " + id);
    }
}
