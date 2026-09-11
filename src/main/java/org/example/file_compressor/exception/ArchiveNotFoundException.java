package org.example.file_compressor.exception;

/**
 * No hay ZIP para ese id, o el id no es un UUID válido.
 * Se traduce en HTTP 404 en {@link GlobalExceptionHandler}.
 */
public class ArchiveNotFoundException extends RuntimeException {

    public ArchiveNotFoundException(String id) {
        super("No se encontró el archivo comprimido: " + id);
    }
}
