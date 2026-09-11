package org.example.file_compressor.service;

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
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

@Service
public class CompressionService {

    private final StorageService storageService;

    public CompressionService(StorageService storageService) {
        this.storageService = storageService;
    }

    public CompressResponse compress(List<MultipartFile> files) {
        validate(files);

        StorageService.StoredZip stored = storageService.newZip();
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
            return new CompressResponse(stored.id(), stored.path().getFileName().toString(), Files.size(stored.path()));
        } catch (IOException ex) {
            storageService.deleteQuietly(stored.id());
            throw new UncheckedIOException("No se pudo leer el archivo comprimido.", ex);
        }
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
