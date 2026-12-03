package org.example.file_compressor.controller;

import org.example.file_compressor.dto.ArchiveContentsResponse;
import org.example.file_compressor.dto.CreatedTransferResponse;
import org.example.file_compressor.service.CompressionService;
import org.example.file_compressor.service.StorageService;
import org.springframework.core.io.FileSystemResource;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.multipart.MultipartFile;

import java.net.URI;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.util.List;

/**
 * API REST bajo {@code /api/files}.
 * <p>
 * No hay listado global: el UUID es el enlace que se comparte y solo quien conoce
 * el token de propietario puede borrar.
 * <p>
 * {@code GET /{id}/entries} y {@code GET /{id}} conviven porque Spring distingue
 * el segmento literal {@code entries}. Un id que no sea UUID lo rechaza el almacenamiento
 * con 404, no un 400, para no filtrar el formato interno.
 */
@RestController
@RequestMapping("/api/files")
public class FileController {

    private static final MediaType ZIP = MediaType.parseMediaType("application/zip");
    static final String OWNER_TOKEN_HEADER = "X-Owner-Token";

    private final CompressionService compressionService;
    private final StorageService storageService;

    public FileController(CompressionService compressionService, StorageService storageService) {
        this.compressionService = compressionService;
        this.storageService = storageService;
    }

    /**
     * Empaqueta los ficheros del campo multipart {@code files} y responde con el id del ZIP.
     * <p>
     * {@code required = false} para que una petición sin partes llegue al servicio
     * (y al JSON de error) en lugar de un 400 genérico de Spring.
     *
     * @param files     archivos a incluir; puede ser {@code null} o vacío
     * @param filename  nombre de descarga opcional; si falta se usa {@code id.zip}
     * @param expiresIn duración ISO-8601 opcional ({@code PT1H}, {@code P7D}); si falta, TTL por defecto
     * @return 201 con {@link CreatedTransferResponse} (incluye el token de propietario) y cabecera {@code Location}
     */
    @PostMapping(path = "/compress", consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    public ResponseEntity<CreatedTransferResponse> compress(
            @RequestParam(value = "files", required = false) List<MultipartFile> files,
            @RequestParam(value = "filename", required = false) String filename,
            @RequestParam(value = "expiresIn", required = false) String expiresIn) {
        CreatedTransferResponse body = compressionService.compress(files, filename, expiresIn);
        return ResponseEntity.created(URI.create("/api/files/" + body.id())).body(body);
    }

    /**
     * Ficheros que contiene el ZIP. 404 si no existe; 410 si caducó.
     */
    @GetMapping("/{id}/entries")
    public ArchiveContentsResponse entries(@PathVariable String id) {
        return compressionService.listEntries(id);
    }

    /**
     * Descarga el ZIP. 404 si no existe; 410 si caducó.
     * {@code Content-Disposition} usa el nombre de descarga, no el UUID del disco.
     */
    @GetMapping("/{id}")
    public ResponseEntity<FileSystemResource> download(@PathVariable String id) {
        StorageService.ActiveArchive archive = storageService.requireActive(id);
        Path path = archive.path();
        FileSystemResource resource = new FileSystemResource(path);
        return ResponseEntity.ok()
                .contentType(ZIP)
                .contentLength(path.toFile().length())
                .header(HttpHeaders.CONTENT_DISPOSITION, contentDisposition(archive.metadata().filename()))
                .body(resource);
    }

    /**
     * Elimina ZIP y metadatos si {@code X-Owner-Token} es el token devuelto al crearlo.
     * 204 si se borró; 404 si no existe o el token falta o no coincide. También borra caducados.
     */
    @DeleteMapping("/{id}")
    public ResponseEntity<Void> delete(
            @PathVariable String id,
            @RequestHeader(value = OWNER_TOKEN_HEADER, required = false) String ownerToken) {
        storageService.delete(id, ownerToken);
        return ResponseEntity.noContent().build();
    }

    /**
     * {@code filename} (ASCII) más {@code filename*} (RFC 5987) para que el navegador
     * conserve letras no ASCII. El {@code +} de {@code URLEncoder} se cambia a {@code %20}:
     * en este header el más no es un espacio.
     */
    static String contentDisposition(String filename) {
        String ascii = filename.replaceAll("[^\\x20-\\x7E]", "_");
        String encoded = URLEncoder.encode(filename, StandardCharsets.UTF_8).replace("+", "%20");
        return "attachment; filename=\"" + ascii + "\"; filename*=UTF-8''" + encoded;
    }
}
