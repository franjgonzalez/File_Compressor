package org.example.file_compressor.service;

import org.example.file_compressor.dto.ArchiveContentsResponse;
import org.example.file_compressor.dto.ArchiveEntry;
import org.example.file_compressor.dto.CreatedTransferResponse;
import org.example.file_compressor.dto.TransferShareOptions;
import org.example.file_compressor.exception.InvalidUploadException;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import org.springframework.web.multipart.MultipartFile;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.time.format.DateTimeParseException;
import java.util.ArrayList;
import java.util.Enumeration;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.regex.Pattern;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;
import java.util.zip.ZipOutputStream;

/**
 * Formato ZIP: validación de la subida, escritura y lectura de entradas.
 */
@Service
public class CompressionService {

    private static final Pattern DOWNLOAD_NAME = Pattern.compile("[\\p{L}\\p{N} ._\\-]+");
    private static final int MAX_DOWNLOAD_STEM = 80;
    private static final int MIN_DOWNLOADS = 1;
    private static final int MAX_DOWNLOADS = 100;
    private static final int MAX_EMAILS = 20;
    private static final int MIN_PASSWORD = 4;
    private static final int MAX_PASSWORD = 72;

    private final StorageService storageService;
    private final MailService mailService;
    private final Duration defaultTtl;
    private final Duration minTtl;
    private final Duration maxTtl;

    public CompressionService(
            StorageService storageService,
            MailService mailService,
            @Value("${app.storage.ttl:24h}") Duration defaultTtl,
            @Value("${app.storage.min-ttl:5m}") Duration minTtl,
            @Value("${app.storage.max-ttl:7d}") Duration maxTtl) {
        this.storageService = storageService;
        this.mailService = mailService;
        this.defaultTtl = defaultTtl;
        this.minTtl = minTtl;
        this.maxTtl = maxTtl;
    }

    public CreatedTransferResponse compress(
            List<MultipartFile> files,
            String filename,
            String expiresIn,
            TransferShareOptions shareOptions,
            String requestBaseUrl) {
        validate(files);
        Duration ttl = ttl(expiresIn);
        TransferShareOptions share = normalizeShare(shareOptions);

        if (filename != null && !filename.isBlank()) {
            String requestedName = downloadFilename(filename, "unused");
            if (storageService.hasActiveFilename(requestedName)) {
                throw new InvalidUploadException(
                        "Ya existe un envío activo con el nombre \"" + requestedName
                                + "\". Elige otro nombre para el ZIP.");
            }
        }

        StorageService.StoredZip stored = storageService.newZip();
        String downloadName = downloadFilename(filename, stored.id());
        try (OutputStream output = Files.newOutputStream(stored.path());
             ZipOutputStream zip = new ZipOutputStream(output)) {
            Set<String> usedNames = new HashSet<>();
            for (MultipartFile file : files) {
                String entryName = uniqueName(usedNames, zipEntryName(file));
                zip.putNextEntry(new ZipEntry(entryName));
                try (InputStream input = file.getInputStream()) {
                    input.transferTo(zip);
                }
                zip.closeEntry();
            }
        } catch (IOException ex) {
            storageService.deleteQuietly(stored.id());
            throw new UncheckedIOException("No se pudo comprimir los archivos.", ex);
        }

        try {
            return storageService.complete(stored, downloadName, ttl, share, requestBaseUrl);
        } catch (RuntimeException ex) {
            storageService.deleteQuietly(stored.id());
            throw ex;
        }
    }

    public ArchiveContentsResponse listEntries(String id, String ownerToken, String recipientToken) {
        StorageService.ActiveArchive archive = storageService.authorize(id, ownerToken, recipientToken, false);
        List<ArchiveEntry> entries = new ArrayList<>();
        try (ZipFile zip = new ZipFile(archive.path().toFile())) {
            Enumeration<? extends ZipEntry> enumeration = zip.entries();
            while (enumeration.hasMoreElements()) {
                ZipEntry entry = enumeration.nextElement();
                if (entry.isDirectory()) {
                    continue;
                }
                long size = entry.getSize();
                entries.add(new ArchiveEntry(entry.getName(), size < 0 ? 0 : size));
            }
        } catch (IOException ex) {
            throw new UncheckedIOException("No se pudo leer el contenido del ZIP.", ex);
        }
        return new ArchiveContentsResponse(
                archive.metadata().id(),
                archive.metadata().filename(),
                archive.metadata().sizeBytes(),
                archive.metadata().expiresAt(),
                entries);
    }

    private TransferShareOptions normalizeShare(TransferShareOptions options) {
        String mode = options == null || options.shareMode() == null || options.shareMode().isBlank()
                ? StorageService.SHARE_LINK
                : options.shareMode().trim().toLowerCase(Locale.ROOT);
        if (!StorageService.SHARE_LINK.equals(mode) && !StorageService.SHARE_EMAIL.equals(mode)) {
            throw new InvalidUploadException("El modo de envío debe ser link o email.");
        }

        int maxDownloads = options == null ? 5 : options.maxDownloadsPerPerson();
        if (maxDownloads < MIN_DOWNLOADS || maxDownloads > MAX_DOWNLOADS) {
            throw new InvalidUploadException(
                    "El límite de descargas por persona debe estar entre " + MIN_DOWNLOADS + " y " + MAX_DOWNLOADS + ".");
        }

        String password = options == null ? null : options.password();
        if (password != null && !password.isBlank()) {
            if (password.length() < MIN_PASSWORD || password.length() > MAX_PASSWORD) {
                throw new InvalidUploadException(
                        "La contraseña debe tener entre " + MIN_PASSWORD + " y " + MAX_PASSWORD + " caracteres.");
            }
        } else {
            password = null;
        }

        List<String> emails = List.of();
        if (StorageService.SHARE_EMAIL.equals(mode)) {
            if (!mailService.enabled()) {
                throw new InvalidUploadException(
                        "El envío por correo no está configurado. Usa el enlace o configura Brevo (app.mail.enabled + BREVO_API_KEY).");
            }
            emails = normalizeEmails(options == null ? null : options.emails());
            if (emails.isEmpty()) {
                throw new InvalidUploadException("Indica al menos un correo electrónico.");
            }
        }

        return new TransferShareOptions(mode, password, maxDownloads, emails);
    }

    private static List<String> normalizeEmails(List<String> raw) {
        if (raw == null || raw.isEmpty()) {
            return List.of();
        }
        Set<String> unique = new LinkedHashSet<>();
        for (String value : raw) {
            if (value == null || value.isBlank()) {
                continue;
            }
            for (String part : value.split("[,;\\s]+")) {
                if (part.isBlank()) {
                    continue;
                }
                String normalized = StorageService.normalizeEmail(part);
                if (normalized == null) {
                    throw new InvalidUploadException("Correo no válido: " + part.trim());
                }
                unique.add(normalized);
            }
        }
        if (unique.size() > MAX_EMAILS) {
            throw new InvalidUploadException("Como máximo " + MAX_EMAILS + " destinatarios.");
        }
        return List.copyOf(unique);
    }

    private void validate(List<MultipartFile> files) {
        if (files == null || files.isEmpty()) {
            throw new InvalidUploadException("Debes enviar al menos un archivo.");
        }
        for (MultipartFile file : files) {
            if (file == null || file.isEmpty()) {
                throw new InvalidUploadException("No se permiten archivos vacíos.");
            }
            zipEntryName(file);
        }
    }

    private Duration ttl(String expiresIn) {
        if (expiresIn == null || expiresIn.isBlank()) {
            return defaultTtl;
        }
        Duration requested;
        try {
            requested = Duration.parse(expiresIn.trim());
        } catch (DateTimeParseException ex) {
            throw new InvalidUploadException(
                    "La caducidad debe ser una duración ISO-8601, por ejemplo PT1H o P7D.");
        }
        if (requested.compareTo(minTtl) < 0 || requested.compareTo(maxTtl) > 0) {
            throw new InvalidUploadException(
                    "La caducidad debe estar entre " + describe(minTtl) + " y " + describe(maxTtl) + ".");
        }
        return requested;
    }

    private static String describe(Duration duration) {
        if (duration.toDays() > 0 && duration.equals(Duration.ofDays(duration.toDays()))) {
            return plural(duration.toDays(), "día", "días");
        }
        if (duration.toHours() > 0 && duration.equals(Duration.ofHours(duration.toHours()))) {
            return plural(duration.toHours(), "hora", "horas");
        }
        return plural(Math.max(1, duration.toMinutes()), "minuto", "minutos");
    }

    private static String plural(long amount, String one, String many) {
        return amount + " " + (amount == 1 ? one : many);
    }

    static String downloadFilename(String requested, String id) {
        if (requested == null || requested.isBlank()) {
            return id + ".zip";
        }
        String name = requested.trim().replace('\\', '/');
        int slash = name.lastIndexOf('/');
        if (slash >= 0) {
            name = name.substring(slash + 1).trim();
        }
        String lower = name.toLowerCase(Locale.ROOT);
        if (lower.endsWith(".zip")) {
            name = name.substring(0, name.length() - 4).trim();
        }
        if (name.isBlank() || ".".equals(name) || "..".equals(name)
                || name.length() > MAX_DOWNLOAD_STEM
                || !DOWNLOAD_NAME.matcher(name).matches()) {
            throw new InvalidUploadException(
                    "El nombre del ZIP solo puede contener letras, números, espacios, puntos y guiones.");
        }
        return name + ".zip";
    }

    private static String zipEntryName(MultipartFile file) {
        String original = file.getOriginalFilename();
        if (original == null || original.isBlank()) {
            throw new InvalidUploadException("Cada archivo debe tener un nombre.");
        }
        Path filename = Path.of(original).getFileName();
        if (filename == null) {
            throw new InvalidUploadException("Nombre de archivo no válido.");
        }
        String name = filename.toString();
        if (name.isBlank() || ".".equals(name) || "..".equals(name)) {
            throw new InvalidUploadException("Nombre de archivo no válido.");
        }
        return name;
    }

    private static String uniqueName(Set<String> usedNames, String baseName) {
        if (usedNames.add(baseName)) {
            return baseName;
        }
        String prefix = baseName;
        String extension = "";
        int dot = baseName.lastIndexOf('.');
        if (dot > 0) {
            prefix = baseName.substring(0, dot);
            extension = baseName.substring(dot);
        }
        int index = 1;
        String candidate;
        do {
            candidate = prefix + " (" + index + ")" + extension;
            index++;
        } while (!usedNames.add(candidate));
        return candidate;
    }
}
