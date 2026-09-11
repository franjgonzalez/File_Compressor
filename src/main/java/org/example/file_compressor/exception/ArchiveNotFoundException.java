package org.example.file_compressor.exception;

public class ArchiveNotFoundException extends RuntimeException {

    public ArchiveNotFoundException(String id) {
        super("No se encontró el archivo comprimido: " + id);
    }
}
