package org.example.file_compressor.controller;

import org.example.file_compressor.dto.CompressResponse;
import org.example.file_compressor.service.CompressionService;
import org.example.file_compressor.service.StorageService;
import org.springframework.core.io.FileSystemResource;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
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

    @PostMapping(path = "/compress", consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    public ResponseEntity<CompressResponse> compress(
            @RequestParam(value = "files", required = false) List<MultipartFile> files) {
        CompressResponse body = compressionService.compress(files);
        return ResponseEntity.created(URI.create("/api/files/" + body.id())).body(body);
    }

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
}
