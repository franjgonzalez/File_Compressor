package org.example.file_compressor.service;

import org.example.file_compressor.exception.ArchiveNotFoundException;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.UUID;

@Service
public class StorageService {

    private final Path directory;

    public StorageService(@Value("${app.storage.directory}") String directory) {
        this.directory = Path.of(directory).toAbsolutePath().normalize();
        try {
            Files.createDirectories(this.directory);
        } catch (IOException ex) {
            throw new IllegalStateException("No se pudo crear el directorio de almacenamiento: " + this.directory, ex);
        }
    }

    public StoredZip newZip() {
        String id = UUID.randomUUID().toString();
        return new StoredZip(id, zipPath(id));
    }

    public Path requireZip(String id) {
        Path path = zipPath(parseId(id));
        if (!Files.isRegularFile(path)) {
            throw new ArchiveNotFoundException(id);
        }
        return path;
    }

    public void deleteQuietly(String id) {
        try {
            Files.deleteIfExists(zipPath(parseId(id)));
        } catch (IOException | RuntimeException ignored) {
            // Best-effort cleanup after a failed compress.
        }
    }

    private String parseId(String id) {
        try {
            return UUID.fromString(id).toString();
        } catch (IllegalArgumentException ex) {
            throw new ArchiveNotFoundException(id);
        }
    }

    private Path zipPath(String id) {
        Path path = directory.resolve(id + ".zip").normalize();
        if (!path.startsWith(directory)) {
            throw new ArchiveNotFoundException(id);
        }
        return path;
    }

    public record StoredZip(String id, Path path) {
    }
}
