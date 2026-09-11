package org.example.file_compressor.service;

import org.example.file_compressor.exception.ArchiveNotFoundException;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.UUID;

/**
 * Persistencia en disco local. Cada ZIP se nombra {@code {uuid}.zip} dentro de
 * {@code app.storage.directory}. No hay base de datos: el UUID es la única clave.
 */
@Service
public class StorageService {

    private final Path directory;

    /**
     * Normaliza a ruta absoluta para que las comprobaciones de contención
     * ({@link Path#startsWith}) no dependan del directorio de trabajo.
     */
    public StorageService(@Value("${app.storage.directory}") String directory) {
        this.directory = Path.of(directory).toAbsolutePath().normalize();
        try {
            Files.createDirectories(this.directory);
        } catch (IOException ex) {
            throw new IllegalStateException("No se pudo crear el directorio de almacenamiento: " + this.directory, ex);
        }
    }

    /**
     * Reserva un nuevo ZIP (aún vacío) con id aleatorio. El llamador escribe el contenido.
     */
    public StoredZip newZip() {
        String id = UUID.randomUUID().toString();
        return new StoredZip(id, zipPath(id));
    }

    /**
     * Devuelve el ZIP existente o lanza {@link ArchiveNotFoundException}.
     * Un id que no sea UUID se trata como no encontrado (404), no como 400,
     * para no distinguir “mal formado” de “no existe”.
     */
    public Path requireZip(String id) {
        Path path = zipPath(parseId(id));
        if (!Files.isRegularFile(path)) {
            throw new ArchiveNotFoundException(id);
        }
        return path;
    }

    /**
     * Borra el ZIP si existe. Los fallos se ignoran: se usa tras un compress a medias,
     * donde preferimos no enmascarar el error original de I/O.
     */
    public void deleteQuietly(String id) {
        try {
            Files.deleteIfExists(zipPath(parseId(id)));
        } catch (IOException | RuntimeException ignored) {
            // Limpieza best-effort; el error de compresión ya se propaga al llamador.
        }
    }

    private String parseId(String id) {
        try {
            return UUID.fromString(id).toString();
        } catch (IllegalArgumentException ex) {
            throw new ArchiveNotFoundException(id);
        }
    }

    /**
     * Resuelve {@code directory/{id}.zip} y rechaza cualquier ruta que escape
     * del directorio de almacenamiento (defensa ante path traversal).
     */
    private Path zipPath(String id) {
        Path path = directory.resolve(id + ".zip").normalize();
        if (!path.startsWith(directory)) {
            throw new ArchiveNotFoundException(id);
        }
        return path;
    }

    /**
     * Par id + ruta absoluta del ZIP recién reservado.
     */
    public record StoredZip(String id, Path path) {
    }
}
