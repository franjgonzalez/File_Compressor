package org.example.file_compressor;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

import java.nio.file.Path;

/**
 * Humo: el contexto de Spring arranca con los beans reales.
 * Los casos de negocio están en {@link org.example.file_compressor.controller.FileControllerTest}.
 * <p>
 * Mismo aislamiento que el test HTTP: directorio temporal y sin scheduling,
 * porque este contexto también crea {@code StorageService} y el job de limpieza.
 */
@SpringBootTest
class FileCompressorApplicationTests {

    @TempDir
    static Path tempDir;

    @DynamicPropertySource
    static void storageDirectory(DynamicPropertyRegistry registry) {
        registry.add("app.storage.directory", () -> tempDir.toString());
        registry.add("spring.task.scheduling.enabled", () -> "false");
    }

    @Test
    void contextLoads() {
    }
}
