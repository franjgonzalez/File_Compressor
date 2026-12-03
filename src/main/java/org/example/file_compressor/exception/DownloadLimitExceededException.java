package org.example.file_compressor.exception;

/**
 * El destinatario ya agotó el número de descargas permitidas.
 */
public class DownloadLimitExceededException extends RuntimeException {

    public DownloadLimitExceededException(String message) {
        super(message);
    }
}
