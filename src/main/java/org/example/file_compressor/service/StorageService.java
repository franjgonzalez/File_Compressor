package org.example.file_compressor.service;

import org.example.file_compressor.dto.CompressResponse;
import org.example.file_compressor.exception.ArchiveExpiredException;
import org.example.file_compressor.exception.ArchiveNotFoundException;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.Comparator;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Stream;

/**
 * Persistencia en disco local. Cada archivo es el par {@code {uuid}.zip} + {@code {uuid}.json}.
 * El JSON es el inventario (tamaño, fechas); no hay base de datos.
 * <p>
 * El sidecar se escribe a mano: el esquema es fijo y los valores (UUID, Instant ISO-8601)
 * no requieren escape. Evita acoplar el disco a Jackson 3 (no visible en compile de Boot 4).
 */
@Service
public class StorageService {

    private static final Pattern SIZE_FIELD = Pattern.compile("\"sizeBytes\"\\s*:\\s*(-?\\d+)");

    private final Path directory;
    private final Duration ttl;
    private final Clock clock;

    public StorageService(
            @Value("${app.storage.directory:./storage}") String directory,
            @Value("${app.storage.ttl:24h}") Duration ttl,
            Clock clock) {
        this.directory = Path.of(directory).toAbsolutePath().normalize();
        this.ttl = ttl;
        this.clock = clock;
        try {
            Files.createDirectories(this.directory);
        } catch (IOException ex) {
            throw new IllegalStateException("No se pudo crear el directorio de almacenamiento: " + this.directory, ex);
        }
    }

    /**
     * Reserva un nuevo ZIP (aún vacío) con id aleatorio. El llamador escribe el contenido
     * y luego {@link #complete(StoredZip)}.
     */
    public StoredZip newZip() {
        String id = UUID.randomUUID().toString();
        return new StoredZip(id, zipPath(id));
    }

    /**
     * Escribe el JSON de metadatos una vez el ZIP está en disco y calcula la caducidad.
     */
    public CompressResponse complete(StoredZip stored) {
        try {
            Instant createdAt = Instant.now(clock);
            CompressResponse metadata = new CompressResponse(
                    stored.id(),
                    stored.path().getFileName().toString(),
                    Files.size(stored.path()),
                    createdAt,
                    createdAt.plus(ttl));
            writeMetadata(metadata);
            return metadata;
        } catch (IOException ex) {
            throw new UncheckedIOException("No se pudieron guardar los metadatos del ZIP.", ex);
        }
    }

    /**
     * ZIP vigente listo para descargar. Caducado → 410; ausente → 404.
     */
    public Path requireZip(String id) {
        CompressResponse metadata = requireMetadata(id);
        if (!isActive(metadata)) {
            throw new ArchiveExpiredException(id);
        }
        Path path = zipPath(metadata.id());
        if (!Files.isRegularFile(path)) {
            throw new ArchiveNotFoundException(id);
        }
        return path;
    }

    /**
     * ZIP aún no caducados, más recientes primero. Omite JSON corrupto o sin fichero .zip.
     */
    public List<CompressResponse> listActive() {
        try (Stream<Path> stream = Files.list(directory)) {
            return stream
                    .filter(path -> path.getFileName().toString().endsWith(".json"))
                    .map(this::readMetadata)
                    .flatMap(Optional::stream)
                    .filter(this::isActive)
                    .filter(metadata -> Files.isRegularFile(zipPath(metadata.id())))
                    .sorted(Comparator.comparing(CompressResponse::createdAt).reversed())
                    .toList();
        } catch (IOException ex) {
            throw new UncheckedIOException("No se pudo listar el almacenamiento.", ex);
        }
    }

    /**
     * Borra ZIP y metadatos. Permite borrar también los ya caducados.
     */
    public void delete(String id) {
        String parsed = parseId(id);
        Path zip = zipPath(parsed);
        Path meta = metaPath(parsed);
        if (!Files.exists(zip) && !Files.exists(meta)) {
            throw new ArchiveNotFoundException(id);
        }
        try {
            Files.deleteIfExists(zip);
            Files.deleteIfExists(meta);
        } catch (IOException ex) {
            throw new UncheckedIOException("No se pudo borrar el archivo comprimido.", ex);
        }
    }

    /**
     * Elimina del disco los ZIP cuya caducidad ya pasó. Lo invoca el job programado.
     */
    public int deleteExpired() {
        try (Stream<Path> stream = Files.list(directory)) {
            List<CompressResponse> expired = stream
                    .filter(path -> path.getFileName().toString().endsWith(".json"))
                    .map(this::readMetadata)
                    .flatMap(Optional::stream)
                    .filter(metadata -> !isActive(metadata))
                    .toList();
            expired.forEach(metadata -> deleteQuietly(metadata.id()));
            return expired.size();
        } catch (IOException ex) {
            throw new UncheckedIOException("No se pudo limpiar el almacenamiento.", ex);
        }
    }

    /**
     * Borra ZIP y JSON si existen. Los fallos se ignoran (compress a medias o limpieza).
     */
    public void deleteQuietly(String id) {
        try {
            String parsed = parseId(id);
            Files.deleteIfExists(zipPath(parsed));
            Files.deleteIfExists(metaPath(parsed));
        } catch (IOException | RuntimeException ignored) {
            // Limpieza best-effort; el error original ya se propaga al llamador.
        }
    }

    private void writeMetadata(CompressResponse metadata) throws IOException {
        String json = """
                {"id":"%s","filename":"%s","sizeBytes":%d,"createdAt":"%s","expiresAt":"%s"}
                """.formatted(
                metadata.id(),
                metadata.filename(),
                metadata.sizeBytes(),
                metadata.createdAt(),
                metadata.expiresAt());
        Files.writeString(metaPath(metadata.id()), json);
    }

    private CompressResponse requireMetadata(String id) {
        return readMetadata(metaPath(parseId(id)))
                .orElseThrow(() -> new ArchiveNotFoundException(id));
    }

    private Optional<CompressResponse> readMetadata(Path path) {
        if (!Files.isRegularFile(path)) {
            return Optional.empty();
        }
        try {
            return Optional.of(parseMetadata(Files.readString(path)));
        } catch (RuntimeException | IOException ex) {
            return Optional.empty();
        }
    }

    private static CompressResponse parseMetadata(String json) {
        return new CompressResponse(
                text(json, "id"),
                text(json, "filename"),
                Long.parseLong(number(json)),
                Instant.parse(text(json, "createdAt")),
                Instant.parse(text(json, "expiresAt")));
    }

    private static String text(String json, String key) {
        Matcher matcher = Pattern.compile("\"" + Pattern.quote(key) + "\"\\s*:\\s*\"([^\"]*)\"").matcher(json);
        if (!matcher.find()) {
            throw new IllegalArgumentException("Falta el campo " + key);
        }
        return matcher.group(1);
    }

    private static String number(String json) {
        Matcher matcher = SIZE_FIELD.matcher(json);
        if (!matcher.find()) {
            throw new IllegalArgumentException("Falta el campo sizeBytes");
        }
        return matcher.group(1);
    }

    private boolean isActive(CompressResponse metadata) {
        return Instant.now(clock).isBefore(metadata.expiresAt());
    }

    private String parseId(String id) {
        try {
            return UUID.fromString(id).toString();
        } catch (IllegalArgumentException ex) {
            throw new ArchiveNotFoundException(id);
        }
    }

    private Path zipPath(String id) {
        return contained(directory.resolve(id + ".zip").normalize(), id);
    }

    private Path metaPath(String id) {
        return contained(directory.resolve(id + ".json").normalize(), id);
    }

    private Path contained(Path path, String id) {
        if (!path.startsWith(directory)) {
            throw new ArchiveNotFoundException(id);
        }
        return path;
    }

    public record StoredZip(String id, Path path) {
    }
}
