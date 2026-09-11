package org.example.file_compressor;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;

/**
 * Arranque de la aplicación. No contiene lógica de negocio: esa vive en
 * {@link org.example.file_compressor.service.CompressionService} y
 * {@link org.example.file_compressor.service.StorageService}.
 */
@SpringBootApplication
public class FileCompressorApplication {

    public static void main(String[] args) {
        SpringApplication.run(FileCompressorApplication.class, args);
    }
}
