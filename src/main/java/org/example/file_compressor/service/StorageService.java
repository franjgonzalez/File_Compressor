package org.example.file_compressor.service;

import org.example.file_compressor.dto.CompressResponse;
import org.example.file_compressor.dto.CreatedTransferResponse;
import org.example.file_compressor.dto.ShareInfoResponse;
import org.example.file_compressor.dto.TransferShareOptions;
import org.example.file_compressor.exception.ArchiveExpiredException;
import org.example.file_compressor.exception.ArchiveNotFoundException;
import org.example.file_compressor.exception.DownloadLimitExceededException;
import org.example.file_compressor.exception.ForbiddenAccessException;
import org.example.file_compressor.exception.UnauthorizedAccessException;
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
import java.util.ArrayList;
import java.util.Base64;
import java.util.HexFormat;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.UUID;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Stream;

/**
 * Disco local. Cada envío es {@code uuid.zip} + {@code uuid.json} (+ {@code uuid.recipients.json}).
 * El UUID es el enlace público; el token de propietario autoriza el borrado; el de destinatario
 * identifica a cada persona para el límite de descargas.
 */
@Service
public class StorageService {

    public static final String SHARE_LINK = "link";
    public static final String SHARE_EMAIL = "email";

    private static final Pattern SIZE_FIELD = Pattern.compile("\"sizeBytes\"\\s*:\\s*(-?\\d+)");
    private static final Pattern INT_FIELD = Pattern.compile("\"maxDownloadsPerPerson\"\\s*:\\s*(-?\\d+)");
    private static final String OWNER_TOKEN_HASH = "ownerTokenHash";
    private static final String PASSWORD_HASH = "passwordHash";
    private static final String SHARE_MODE = "shareMode";

    private final Path directory;
    private final Clock clock;
    private final SecureRandom random = new SecureRandom();
    private final MailService mailService;
    private final String publicBaseUrl;

    public StorageService(
            @Value("${app.storage.directory:./storage}") String directory,
            @Value("${app.public-base-url:}") String publicBaseUrl,
            Clock clock,
            MailService mailService) {
        this.directory = Path.of(directory).toAbsolutePath().normalize();
        this.publicBaseUrl = publicBaseUrl == null ? "" : publicBaseUrl.replaceAll("/$", "");
        this.clock = clock;
        this.mailService = mailService;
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

    /**
     * True si ya hay un ZIP vigente con ese nombre de descarga (sin distinguir mayúsculas).
     */
    public boolean hasActiveFilename(String filename) {
        if (filename == null || filename.isBlank()) {
            return false;
        }
        String target = filename.toLowerCase(Locale.ROOT);
        try (Stream<Path> stream = Files.list(directory)) {
            return stream
                    .filter(path -> {
                        String name = path.getFileName().toString();
                        return name.endsWith(".json") && !name.endsWith(".recipients.json");
                    })
                    .map(this::readRecord)
                    .flatMap(Optional::stream)
                    .filter(record -> isActive(record.metadata()))
                    .anyMatch(record -> record.metadata().filename().toLowerCase(Locale.ROOT).equals(target));
        } catch (IOException ex) {
            throw new UncheckedIOException("No se pudo comprobar si el nombre del ZIP está en uso.", ex);
        }
    }

    /**
     * Persiste metadatos, destinatarios (si hay) y envía correos en modo {@code email}.
     */
    public CreatedTransferResponse complete(
            StoredZip stored,
            String filename,
            Duration ttl,
            TransferShareOptions share,
            String requestBaseUrl) {
        try {
            Instant createdAt = Instant.now(clock);
            CompressResponse metadata = new CompressResponse(
                    stored.id(),
                    filename,
                    Files.size(stored.path()),
                    createdAt,
                    createdAt.plus(ttl));
            String ownerToken = newSecret();
            String passwordHash = passwordHash(share.password());
            writeMetadata(metadata, hash(ownerToken), passwordHash, share.shareMode(), share.maxDownloadsPerPerson());

            List<Recipient> recipients = new ArrayList<>();
            List<String> plainTokens = new ArrayList<>();
            if (SHARE_EMAIL.equals(share.shareMode())) {
                for (String email : share.emails()) {
                    String token = newSecret();
                    recipients.add(new Recipient(hash(token), email, 0));
                    plainTokens.add(token);
                }
            }
            writeRecipients(stored.id(), recipients);

            int emailsSent = 0;
            if (SHARE_EMAIL.equals(share.shareMode())) {
                String base = resolveBaseUrl(requestBaseUrl);
                for (int i = 0; i < recipients.size(); i++) {
                    String url = base + "/d/" + stored.id() + "?t=" + plainTokens.get(i);
                    mailService.sendTransferLink(
                            recipients.get(i).email(),
                            filename,
                            url,
                            metadata.expiresAt().toString());
                    emailsSent++;
                }
            }

            return CreatedTransferResponse.of(
                    metadata,
                    ownerToken,
                    share.shareMode(),
                    passwordHash != null,
                    share.maxDownloadsPerPerson(),
                    emailsSent);
        } catch (IOException ex) {
            throw new UncheckedIOException("No se pudieron guardar los metadatos del ZIP.", ex);
        }
    }

    public ActiveArchive requireActive(String id) {
        TransferRecord record = requireRecord(id);
        if (!isActive(record.metadata())) {
            throw new ArchiveExpiredException(id);
        }
        Path path = zipPath(record.metadata().id());
        if (!Files.isRegularFile(path)) {
            throw new ArchiveNotFoundException(id);
        }
        return new ActiveArchive(record, path);
    }

    public ShareInfoResponse shareInfo(String id) {
        ActiveArchive archive = requireActive(id);
        TransferRecord record = archive.record();
        return new ShareInfoResponse(
                record.metadata().id(),
                record.metadata().filename(),
                record.metadata().sizeBytes(),
                record.metadata().expiresAt(),
                record.passwordHash() != null,
                record.shareMode(),
                record.maxDownloadsPerPerson());
    }

    /**
     * Identifica al destinatario y comprueba la contraseña si existe.
     * <ul>
     *   <li>Token de correo ({@code ?t=}) o token ya guardado en el navegador.</li>
     *   <li>Modo enlace sin token: crea un destinatario anónimo (el navegador guarda el token).</li>
     *   <li>Modo email sin token: exige un correo invitado.</li>
     * </ul>
     */
    public AccessGrant access(String id, String email, String password, String recipientToken) {
        ActiveArchive archive = requireActive(id);
        TransferRecord record = archive.record();
        verifyPassword(record, password);

        List<Recipient> recipients = new ArrayList<>(readRecipients(record.metadata().id()));
        String plainToken = recipientToken;
        Recipient match = null;

        if (plainToken != null && !plainToken.isBlank()) {
            String tokenHash = hash(plainToken);
            match = recipients.stream()
                    .filter(r -> MessageDigest.isEqual(
                            r.tokenHash().getBytes(StandardCharsets.US_ASCII),
                            tokenHash.getBytes(StandardCharsets.US_ASCII)))
                    .findFirst()
                    .orElseThrow(() -> new ForbiddenAccessException("No tienes acceso a este envío."));
        } else if (SHARE_LINK.equals(record.shareMode())) {
            // Enlace copiable: no pedimos correo. Cada navegador obtiene su propio token.
            plainToken = newSecret();
            match = new Recipient(hash(plainToken), "anonymous", 0);
            recipients.add(match);
            writeRecipients(record.metadata().id(), recipients);
        } else {
            String normalized = normalizeEmail(email);
            if (normalized == null) {
                throw new UnauthorizedAccessException("Indica un correo electrónico válido.");
            }
            Optional<Recipient> existing = recipients.stream()
                    .filter(r -> r.email().equals(normalized))
                    .findFirst();
            if (existing.isPresent()) {
                plainToken = newSecret();
                Recipient updated = new Recipient(hash(plainToken), normalized, existing.get().downloadCount());
                recipients.removeIf(r -> r.email().equals(normalized));
                recipients.add(updated);
                match = updated;
                writeRecipients(record.metadata().id(), recipients);
            } else {
                throw new ForbiddenAccessException("Este correo no está invitado a este envío.");
            }
        }

        int remaining = record.maxDownloadsPerPerson() - match.downloadCount();
        if (remaining <= 0) {
            throw new DownloadLimitExceededException(
                    "Has agotado el límite de " + record.maxDownloadsPerPerson() + " descargas.");
        }
        return new AccessGrant(plainToken, remaining);
    }

    /**
     * Autoriza lectura/descarga: token de propietario (sin límite) o de destinatario.
     * {@code consumeDownload} solo aplica al destinatario en la descarga real.
     */
    public ActiveArchive authorize(String id, String ownerToken, String recipientToken, boolean consumeDownload) {
        ActiveArchive archive = requireActive(id);
        if (ownerToken != null && !ownerToken.isBlank() && ownerMatches(archive.record(), ownerToken)) {
            return archive;
        }
        if (recipientToken == null || recipientToken.isBlank()) {
            throw new UnauthorizedAccessException("Necesitas desbloquear el envío antes de continuar.");
        }
        String tokenHash = hash(recipientToken);
        List<Recipient> recipients = new ArrayList<>(readRecipients(archive.record().metadata().id()));
        int index = -1;
        for (int i = 0; i < recipients.size(); i++) {
            if (MessageDigest.isEqual(
                    recipients.get(i).tokenHash().getBytes(StandardCharsets.US_ASCII),
                    tokenHash.getBytes(StandardCharsets.US_ASCII))) {
                index = i;
                break;
            }
        }
        if (index < 0) {
            throw new ForbiddenAccessException("No tienes acceso a este envío.");
        }
        Recipient recipient = recipients.get(index);
        if (recipient.downloadCount() >= archive.record().maxDownloadsPerPerson()) {
            throw new DownloadLimitExceededException(
                    "Has agotado el límite de " + archive.record().maxDownloadsPerPerson() + " descargas.");
        }
        if (consumeDownload) {
            recipients.set(index, new Recipient(recipient.tokenHash(), recipient.email(), recipient.downloadCount() + 1));
            writeRecipients(archive.record().metadata().id(), recipients);
        }
        return archive;
    }

    public void delete(String id, String ownerToken) {
        String parsed = parseId(id);
        Path zip = zipPath(parsed);
        Path meta = metaPath(parsed);
        if (ownerToken == null || ownerToken.isBlank()) {
            throw new ArchiveNotFoundException(id);
        }
        String expected;
        try {
            if (!Files.isRegularFile(meta)) {
                throw new ArchiveNotFoundException(id);
            }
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
            Files.deleteIfExists(recipientsPath(parsed));
        } catch (IOException ex) {
            throw new UncheckedIOException("No se pudo borrar el archivo comprimido.", ex);
        }
    }

    public int deleteExpired() {
        try (Stream<Path> stream = Files.list(directory)) {
            List<CompressResponse> expired = stream
                    .filter(path -> path.getFileName().toString().endsWith(".json"))
                    .filter(path -> !path.getFileName().toString().endsWith(".recipients.json"))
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

    public void deleteQuietly(String id) {
        try {
            String parsed = parseId(id);
            Files.deleteIfExists(zipPath(parsed));
            Files.deleteIfExists(metaPath(parsed));
            Files.deleteIfExists(recipientsPath(parsed));
        } catch (IOException | RuntimeException ignored) {
            // Limpieza best-effort.
        }
    }

    private void verifyPassword(TransferRecord record, String password) {
        if (record.passwordHash() == null) {
            return;
        }
        if (password == null || password.isBlank()
                || !MessageDigest.isEqual(
                record.passwordHash().getBytes(StandardCharsets.US_ASCII),
                hash(password).getBytes(StandardCharsets.US_ASCII))) {
            throw new UnauthorizedAccessException("Contraseña incorrecta.");
        }
    }

    private boolean ownerMatches(TransferRecord record, String ownerToken) {
        return MessageDigest.isEqual(
                record.ownerTokenHash().getBytes(StandardCharsets.US_ASCII),
                hash(ownerToken).getBytes(StandardCharsets.US_ASCII));
    }

    private static String passwordHash(String password) {
        if (password == null || password.isBlank()) {
            return null;
        }
        return hash(password);
    }

    private String resolveBaseUrl(String requestBaseUrl) {
        if (!publicBaseUrl.isBlank()) {
            return publicBaseUrl;
        }
        if (requestBaseUrl != null && !requestBaseUrl.isBlank()) {
            return requestBaseUrl.replaceAll("/$", "");
        }
        return "http://localhost:8080";
    }

    private void writeMetadata(
            CompressResponse metadata,
            String ownerTokenHash,
            String passwordHash,
            String shareMode,
            int maxDownloadsPerPerson) throws IOException {
        String passwordField = passwordHash == null ? "" : ",\"passwordHash\":\"" + passwordHash + "\"";
        String json = """
                {"id":"%s","filename":"%s","sizeBytes":%d,"createdAt":"%s","expiresAt":"%s","ownerTokenHash":"%s","shareMode":"%s","maxDownloadsPerPerson":%d%s}
                """.formatted(
                metadata.id(),
                metadata.filename(),
                metadata.sizeBytes(),
                metadata.createdAt(),
                metadata.expiresAt(),
                ownerTokenHash,
                shareMode,
                maxDownloadsPerPerson,
                passwordField);
        Files.writeString(metaPath(metadata.id()), json);
    }

    private void writeRecipients(String id, List<Recipient> recipients) {
        StringBuilder json = new StringBuilder("[");
        for (int i = 0; i < recipients.size(); i++) {
            Recipient r = recipients.get(i);
            if (i > 0) {
                json.append(',');
            }
            // email ya validado: solo caracteres seguros para JSON sin escape.
            json.append("{\"tokenHash\":\"")
                    .append(r.tokenHash())
                    .append("\",\"email\":\"")
                    .append(r.email())
                    .append("\",\"downloadCount\":")
                    .append(r.downloadCount())
                    .append('}');
        }
        json.append(']');
        try {
            Files.writeString(recipientsPath(id), json.toString());
        } catch (IOException ex) {
            throw new UncheckedIOException("No se pudieron guardar los destinatarios.", ex);
        }
    }

    private List<Recipient> readRecipients(String id) {
        Path path = recipientsPath(id);
        if (!Files.isRegularFile(path)) {
            return List.of();
        }
        try {
            String json = Files.readString(path).trim();
            if (json.isEmpty() || "[]".equals(json)) {
                return List.of();
            }
            List<Recipient> result = new ArrayList<>();
            Matcher matcher = Pattern.compile(
                    "\\{\\s*\"tokenHash\"\\s*:\\s*\"([^\"]+)\"\\s*,\\s*\"email\"\\s*:\\s*\"([^\"]+)\"\\s*,\\s*\"downloadCount\"\\s*:\\s*(-?\\d+)\\s*\\}"
            ).matcher(json);
            while (matcher.find()) {
                result.add(new Recipient(matcher.group(1), matcher.group(2), Integer.parseInt(matcher.group(3))));
            }
            return result;
        } catch (IOException | RuntimeException ex) {
            return List.of();
        }
    }

    private String newSecret() {
        byte[] bytes = new byte[32];
        random.nextBytes(bytes);
        return Base64.getUrlEncoder().withoutPadding().encodeToString(bytes);
    }

    private static String hash(String value) {
        try {
            byte[] digest = MessageDigest.getInstance("SHA-256")
                    .digest(value.getBytes(StandardCharsets.UTF_8));
            return HexFormat.of().formatHex(digest);
        } catch (NoSuchAlgorithmException ex) {
            throw new IllegalStateException("SHA-256 no disponible.", ex);
        }
    }

    static String normalizeEmail(String email) {
        if (email == null || email.isBlank()) {
            return null;
        }
        String normalized = email.trim().toLowerCase(Locale.ROOT);
        if (!normalized.matches("[a-z0-9._%+\\-]+@[a-z0-9.\\-]+\\.[a-z]{2,}") || normalized.length() > 254) {
            return null;
        }
        return normalized;
    }

    private TransferRecord requireRecord(String id) {
        return readRecord(metaPath(parseId(id)))
                .orElseThrow(() -> new ArchiveNotFoundException(id));
    }

    private Optional<CompressResponse> readMetadata(Path path) {
        return readRecord(path).map(TransferRecord::metadata);
    }

    private Optional<TransferRecord> readRecord(Path path) {
        if (!Files.isRegularFile(path)) {
            return Optional.empty();
        }
        try {
            return Optional.of(parseRecord(Files.readString(path)));
        } catch (RuntimeException | IOException ex) {
            return Optional.empty();
        }
    }

    private static TransferRecord parseRecord(String json) {
        CompressResponse metadata = new CompressResponse(
                text(json, "id"),
                text(json, "filename"),
                Long.parseLong(number(json, SIZE_FIELD, "sizeBytes")),
                Instant.parse(text(json, "createdAt")),
                Instant.parse(text(json, "expiresAt")));
        String ownerTokenHash = text(json, OWNER_TOKEN_HASH);
        String passwordHash = optionalText(json, PASSWORD_HASH).filter(s -> !s.isBlank()).orElse(null);
        String shareMode = optionalText(json, SHARE_MODE).orElse(SHARE_LINK);
        int maxDownloads = Integer.parseInt(number(json, INT_FIELD, "maxDownloadsPerPerson"));
        return new TransferRecord(metadata, ownerTokenHash, passwordHash, shareMode, maxDownloads);
    }

    private static String text(String json, String key) {
        return optionalText(json, key)
                .orElseThrow(() -> new IllegalArgumentException("Falta el campo " + key));
    }

    private static Optional<String> optionalText(String json, String key) {
        Matcher matcher = Pattern.compile("\"" + Pattern.quote(key) + "\"\\s*:\\s*\"([^\"]*)\"").matcher(json);
        return matcher.find() ? Optional.of(matcher.group(1)) : Optional.empty();
    }

    private static String number(String json, Pattern pattern, String field) {
        Matcher matcher = pattern.matcher(json);
        if (!matcher.find()) {
            throw new IllegalArgumentException("Falta el campo " + field);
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

    private Path recipientsPath(String id) {
        return contained(directory.resolve(id + ".recipients.json").normalize(), id);
    }

    private Path contained(Path path, String id) {
        if (!path.startsWith(directory)) {
            throw new ArchiveNotFoundException(id);
        }
        return path;
    }

    public record StoredZip(String id, Path path) {
    }

    public record ActiveArchive(TransferRecord record, Path path) {
        public CompressResponse metadata() {
            return record.metadata();
        }
    }

    public record TransferRecord(
            CompressResponse metadata,
            String ownerTokenHash,
            String passwordHash,
            String shareMode,
            int maxDownloadsPerPerson
    ) {
    }

    public record Recipient(String tokenHash, String email, int downloadCount) {
    }

    public record AccessGrant(String recipientToken, int downloadsRemaining) {
    }
}
