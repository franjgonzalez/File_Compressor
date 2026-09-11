package org.example.file_compressor;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.context.annotation.Bean;
import org.springframework.scheduling.annotation.EnableScheduling;

import java.time.Clock;

/**
 * Arranque de la aplicación. No contiene lógica de negocio: esa vive en
 * {@link org.example.file_compressor.service.CompressionService} y
 * {@link org.example.file_compressor.service.StorageService}.
 */
@SpringBootApplication
@EnableScheduling
public class FileCompressorApplication {

    public static void main(String[] args) {
        SpringApplication.run(FileCompressorApplication.class, args);
    }

    /**
     * Reloj UTC inyectable para calcular caducidad y para tests deterministas.
     */
    @Bean
    Clock clock() {
        return Clock.systemUTC();
    }
}
