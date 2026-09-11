package org.example.file_compressor.service;

import org.example.file_compressor.dto.ArchiveContentsResponse;
import org.example.file_compressor.dto.ArchiveEntry;
import org.example.file_compressor.dto.CompressResponse;
import org.example.file_compressor.exception.InvalidUploadException;
import org.springframework.stereotype.Service;
import org.springframework.web.multipart.MultipartFile;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Enumeration;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.regex.Pattern;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;
import java.util.zip.ZipOutputStream;

/**
 * Formato ZIP: validación de la subida, escritura y lectura de entradas.
 * <p>
 * No elige la ruta en disco ni la caducidad: reserva un {@code StoredZip} y llama a
 * {@code complete} cuando el archivo está íntegro. Si falla a mitad, borra el par
 * zip/json para no dejar basura.
 * <p>
 * Los topes de tamaño los aplica Spring ({@code spring.servlet.multipart.*});
 * duplicarlos aquí desincronizaría API y configuración.
 */
@Service
public class CompressionService {

    /**
     * Letras, dígitos, espacio, punto, guion y guion bajo. Sin comillas ni barras:
     * el sidecar JSON se escribe sin escape.
     */
    private static final Pattern DOWNLOAD_NAME = Pattern.compile("[\\p{L}\\p{N} ._\\-]+");
    private static final int MAX_DOWNLOAD_STEM = 80;

    private final StorageService storageService;

    public CompressionService(StorageService storageService) {
        this.storageService = storageService;
    }

    /**
     * Valida, escribe el ZIP en disco y devuelve metadatos para la API.
     * Si la escritura falla, intenta borrar el fichero a medias.
     *
     * @param files    archivos a incluir
     * @param filename nombre de descarga; vacío o nulo → {@code id.zip}
     */
    public CompressResponse compress(List<MultipartFile> files, String filename) {
        validate(files);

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
            return storageService.complete(stored, downloadName);
        } catch (RuntimeException ex) {
            storageService.deleteQuietly(stored.id());
            throw ex;
        }
    }

    /**
     * Entradas del ZIP vigente. 404 / 410 las lanza el almacenamiento.
     */
    public ArchiveContentsResponse listEntries(String id) {
        StorageService.ActiveArchive archive = storageService.requireActive(id);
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
        return new ArchiveContentsResponse(archive.metadata().id(), archive.metadata().filename(), entries);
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

    /**
     * Nombre de descarga. En disco el ZIP sigue siendo {@code id.zip}.
     * El alfabeto evita romper el sidecar JSON y la cabecera Content-Disposition.
     */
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

    /**
     * Usa solo el último segmento del nombre original. Así {@code ../secret.txt}
     * entra en el ZIP como {@code secret.txt} y no como ruta relativa.
     */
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

    /**
     * Las entradas ZIP no pueden repetir nombre. El sufijo {@code (n)} se inserta
     * antes de la extensión. {@code lastIndexOf('.') > 0} evita tratar {@code .gitignore}
     * como extensión vacía.
     */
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
