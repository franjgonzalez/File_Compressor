package org.example.file_compressor.service;

import org.example.file_compressor.dto.CompressResponse;
import org.example.file_compressor.dto.CreatedTransferResponse;
import org.example.file_compressor.exception.ArchiveExpiredException;
import org.example.file_compressor.exception.ArchiveNotFoundException;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.security.SecureRandom;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.Base64;
import java.util.HexFormat;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Stream;

/**
 * Disco local. Cada archivo es el par {@code uuid.zip} + {@code uuid.json}.
 * El JSON es el inventario (tamaño, fechas, nombre de descarga, hash del token de
 * propietario); no hay base de datos. El UUID es la clave pública del enlace; el token
 * de propietario, que solo se guarda como SHA-256, autoriza el borrado.
 * <p>
 * El sidecar se formatea a mano. UUID, enteros e Instant ISO-8601 no necesitan escape.
 * El nombre de descarga está acotado en {@code CompressionService} para no meter
 * comillas ni barras en el JSON. Jackson 3 se queda en HTTP: un cambio de mapper
 * no debe reescribir el inventario.
 */
@Service
public class StorageService {

    private static final Pattern SIZE_FIELD = Pattern.compile("\"sizeBytes\"\\s*:\\s*(-?\\d+)");
    private static final String OWNER_TOKEN_HASH = "ownerTokenHash";

    private final Path directory;
    private final Clock clock;
    private final SecureRandom random = new SecureRandom();

    /**
     * {@code directory} admite rutas relativas ({@code ./storage}). El directorio se crea al arrancar.
     */
    public StorageService(
            @Value("${app.storage.directory:./storage}") String directory,
            Clock clock) {
        this.directory = Path.of(directory).toAbsolutePath().normalize();
        this.clock = clock;
        try {
            Files.createDirectories(this.directory);
        } catch (IOException ex) {
            throw new IllegalStateException("No se pudo crear el directorio de almacenamiento: " + this.directory, ex);
        }
    }

    /**
     * Reserva un ZIP vacío identificado por UUID. El llamador escribe los bytes
     * y cierra con {@link #complete(StoredZip, String, Duration)}.
     */
    public StoredZip newZip() {
        String id = UUID.randomUUID().toString();
        return new StoredZip(id, zipPath(id));
    }

    /**
     * Escribe el JSON de metadatos una vez el ZIP está en disco y fija la caducidad a {@code ttl}
     * desde ahora. {@code filename} es el nombre de descarga; en disco el fichero sigue siendo
     * {@code id.zip}. El rango de {@code ttl} lo valida {@code CompressionService}.
     */
    public CreatedTransferResponse complete(StoredZip stored, String filename, Duration ttl) {
        try {
            Instant createdAt = Instant.now(clock);
            CompressResponse metadata = new CompressResponse(
                    stored.id(),
                    filename,
                    Files.size(stored.path()),
                    createdAt,
                    createdAt.plus(ttl));
            String ownerToken = newOwnerToken();
            writeMetadata(metadata, hash(ownerToken));
            return CreatedTransferResponse.of(metadata, ownerToken);
        } catch (IOException ex) {
            throw new UncheckedIOException("No se pudieron guardar los metadatos del ZIP.", ex);
        }
    }

    /**
     * ZIP vigente y su metadato. Caducado → 410; ausente o JSON ilegible → 404.
     * Usar este método (no abrir el {@code .zip} a ciegas) para respetar el TTL.
     */
    public ActiveArchive requireActive(String id) {
        CompressResponse metadata = requireMetadata(id);
        if (!isActive(metadata)) {
            throw new ArchiveExpiredException(id);
        }
        Path path = zipPath(metadata.id());
        if (!Files.isRegularFile(path)) {
            throw new ArchiveNotFoundException(id);
        }
        return new ActiveArchive(metadata, path);
    }

    /**
     * Borra ZIP y metadatos, incluidos los ya caducados, si {@code ownerToken} es el
     * que se devolvió al crearlo. Token ausente, erróneo o sidecar sin hash → 404:
     * quien solo tiene el enlace no distingue «no es tuyo» de «no existe».
     */
    public void delete(String id, String ownerToken) {
        String parsed = parseId(id);
        Path zip = zipPath(parsed);
        Path meta = metaPath(parsed);
        if (ownerToken == null || ownerToken.isBlank()) {
            throw new ArchiveNotFoundException(id);
        }
        String expected;
        try {
            expected = optionalText(Files.readString(meta), OWNER_TOKEN_HASH)
                    .orElseThrow(() -> new ArchiveNotFoundException(id));
        } catch (IOException ex) {
            throw new ArchiveNotFoundException(id);
        }
        if (!MessageDigest.isEqual(
                expected.getBytes(StandardCharsets.US_ASCII),
                hash(ownerToken).getBytes(StandardCharsets.US_ASCII))) {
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

    private void writeMetadata(CompressResponse metadata, String ownerTokenHash) throws IOException {
        // Sin escape: id y fechas son ISO/UUID, el hash es hexadecimal y filename ya pasó el alfabeto seguro.
        String json = """
                {"id":"%s","filename":"%s","sizeBytes":%d,"createdAt":"%s","expiresAt":"%s","ownerTokenHash":"%s"}
                """.formatted(
                metadata.id(),
                metadata.filename(),
                metadata.sizeBytes(),
                metadata.createdAt(),
                metadata.expiresAt(),
                ownerTokenHash);
        Files.writeString(metaPath(metadata.id()), json);
    }

    /** 256 bits aleatorios en Base64 URL sin relleno: cabe en una cabecera sin escapar. */
    private String newOwnerToken() {
        byte[] bytes = new byte[32];
        random.nextBytes(bytes);
        return Base64.getUrlEncoder().withoutPadding().encodeToString(bytes);
    }

    /**
     * SHA-256 en hexadecimal. Basta un hash sin sal: el token es aleatorio de 256 bits,
     * no una contraseña elegida por una persona.
     */
    private static String hash(String ownerToken) {
        try {
            byte[] digest = MessageDigest.getInstance("SHA-256")
                    .digest(ownerToken.getBytes(StandardCharsets.UTF_8));
            return HexFormat.of().formatHex(digest);
        } catch (NoSuchAlgorithmException ex) {
            throw new IllegalStateException("SHA-256 no disponible.", ex);
        }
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
        return optionalText(json, key)
                .orElseThrow(() -> new IllegalArgumentException("Falta el campo " + key));
    }

    private static Optional<String> optionalText(String json, String key) {
        Matcher matcher = Pattern.compile("\"" + Pattern.quote(key) + "\"\\s*:\\s*\"([^\"]*)\"").matcher(json);
        return matcher.find() ? Optional.of(matcher.group(1)) : Optional.empty();
    }

    private static String number(String json) {
        Matcher matcher = SIZE_FIELD.matcher(json);
        if (!matcher.find()) {
            throw new IllegalArgumentException("Falta el campo sizeBytes");
        }
        return matcher.group(1);
    }

    /**
     * Vigente solo si ahora es estrictamente anterior a {@code expiresAt}.
     * En el instante exacto de caducidad el archivo ya no es descargable.
     */
    private boolean isActive(CompressResponse metadata) {
        return Instant.now(clock).isBefore(metadata.expiresAt());
    }

    /**
     * Un id que no es UUID se trata como «no encontrado»: no se revela el formato
     * interno ni se distingue un 400 de un 404.
     */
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

    /**
     * Impide que un id malicioso resuelva fuera de {@code directory}
     * ({@code ..} u otras normalizaciones).
     */
    private Path contained(Path path, String id) {
        if (!path.startsWith(directory)) {
            throw new ArchiveNotFoundException(id);
        }
        return path;
    }

    /** Reserva de disco: el ZIP aún no tiene metadatos. */
    public record StoredZip(String id, Path path) {
    }

    /** ZIP vigente listo para leer o descargar. */
    public record ActiveArchive(CompressResponse metadata, Path path) {
    }
}
