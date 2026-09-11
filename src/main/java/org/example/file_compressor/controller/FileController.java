package org.example.file_compressor.controller;

import org.example.file_compressor.dto.ArchiveListResponse;
import org.example.file_compressor.dto.CompressResponse;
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
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.multipart.MultipartFile;

import java.net.URI;
import java.nio.file.Path;
import java.util.List;

/**
 * API REST de compresión, listado, descarga y borrado.
 * <p>
 * No valida ni escribe en disco: delega en los servicios para no duplicar
 * reglas de negocio si mañana hay otro cliente además de la UI.
 */
@RestController
@RequestMapping("/api/files")
public class FileController {

    private static final MediaType ZIP = MediaType.parseMediaType("application/zip");

    private final CompressionService compressionService;
    private final StorageService storageService;

    public FileController(CompressionService compressionService, StorageService storageService) {
        this.compressionService = compressionService;
        this.storageService = storageService;
    }

    /**
     * ZIP vigentes, del más reciente al más antiguo. Los caducados no aparecen.
     */
    @GetMapping
    public ArchiveListResponse list() {
        return new ArchiveListResponse(storageService.listActive());
    }

    /**
     * Empaqueta los ficheros del campo multipart {@code files} y responde con el id del ZIP.
     * <p>
     * {@code required = false} para que una petición sin partes llegue al servicio
     * (y al JSON de error) en lugar de un 400 genérico de Spring.
     *
     * @param files archivos a incluir; puede ser {@code null} o vacío
     * @return 201 con {@link CompressResponse} y cabecera {@code Location}
     */
    @PostMapping(path = "/compress", consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    public ResponseEntity<CompressResponse> compress(
            @RequestParam(value = "files", required = false) List<MultipartFile> files) {
        CompressResponse body = compressionService.compress(files);
        return ResponseEntity.created(URI.create("/api/files/" + body.id())).body(body);
    }

    /**
     * Descarga el ZIP. 404 si no existe; 410 si caducó.
     */
    @GetMapping("/{id}")
    public ResponseEntity<FileSystemResource> download(@PathVariable String id) {
        Path path = storageService.requireZip(id);
        FileSystemResource resource = new FileSystemResource(path);
        return ResponseEntity.ok()
                .contentType(ZIP)
                .contentLength(path.toFile().length())
                .header(HttpHeaders.CONTENT_DISPOSITION, "attachment; filename=\"" + path.getFileName() + "\"")
                .body(resource);
    }

    /**
     * Elimina ZIP y metadatos. 204 si existía; 404 si no. También borra caducados.
     */
    @DeleteMapping("/{id}")
    public ResponseEntity<Void> delete(@PathVariable String id) {
        storageService.delete(id);
        return ResponseEntity.noContent().build();
    }
}
