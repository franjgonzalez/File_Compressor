package org.example.file_compressor;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.context.annotation.Bean;
import org.springframework.scheduling.annotation.EnableScheduling;

import java.time.Clock;

/**
 * Arranque de Spring Boot. La lógica vive en los servicios, no aquí.
 * {@link EnableScheduling} activa {@code ExpiredArchiveCleanupJob}; los tests
 * lo apagan con {@code spring.task.scheduling.enabled=false}.
 */
@SpringBootApplication
@EnableScheduling
public class FileCompressorApplication {

    public static void main(String[] args) {
        SpringApplication.run(FileCompressorApplication.class, args);
    }

    /**
     * Reloj UTC compartido. Inyectable para calcular {@code expiresAt} y, si hace falta,
     * sustituirlo en pruebas sin tocar el reloj del sistema.
     */
    @Bean
    Clock clock() {
        return Clock.systemUTC();
    }
}
