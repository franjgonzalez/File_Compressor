package org.example.file_compressor.controller;

import org.example.file_compressor.dto.AccessRequest;
import org.example.file_compressor.dto.AccessResponse;
import org.example.file_compressor.dto.ArchiveContentsResponse;
import org.example.file_compressor.dto.CreatedTransferResponse;
import org.example.file_compressor.dto.ShareInfoResponse;
import org.example.file_compressor.dto.TransferShareOptions;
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
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.multipart.MultipartFile;
import org.springframework.web.servlet.support.ServletUriComponentsBuilder;

import java.net.URI;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.util.List;

/**
 * API REST bajo {@code /api/files}.
 * <p>
 * El UUID es el enlace público. El destinatario se identifica con {@code X-Recipient-Token}
 * (tras {@code POST /{id}/access}); el propietario con {@code X-Owner-Token}.
 */
@RestController
@RequestMapping("/api/files")
public class FileController {

    private static final MediaType ZIP = MediaType.parseMediaType("application/zip");
    static final String OWNER_TOKEN_HEADER = "X-Owner-Token";
    static final String RECIPIENT_TOKEN_HEADER = "X-Recipient-Token";

    private final CompressionService compressionService;
    private final StorageService storageService;

    public FileController(CompressionService compressionService, StorageService storageService) {
        this.compressionService = compressionService;
        this.storageService = storageService;
    }

    @PostMapping(path = "/compress", consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    public ResponseEntity<CreatedTransferResponse> compress(
            @RequestParam(value = "files", required = false) List<MultipartFile> files,
            @RequestParam(value = "filename", required = false) String filename,
            @RequestParam(value = "expiresIn", required = false) String expiresIn,
            @RequestParam(value = "shareMode", required = false) String shareMode,
            @RequestParam(value = "password", required = false) String password,
            @RequestParam(value = "maxDownloadsPerPerson", required = false) Integer maxDownloadsPerPerson,
            @RequestParam(value = "emails", required = false) List<String> emails) {
        TransferShareOptions share = new TransferShareOptions(
                shareMode,
                password,
                maxDownloadsPerPerson == null ? 5 : maxDownloadsPerPerson,
                emails);
        String baseUrl = ServletUriComponentsBuilder.fromCurrentContextPath().build().toUriString();
        CreatedTransferResponse body = compressionService.compress(files, filename, expiresIn, share, baseUrl);
        return ResponseEntity.created(URI.create("/api/files/" + body.id())).body(body);
    }

    @GetMapping("/{id}/share-info")
    public ShareInfoResponse shareInfo(@PathVariable String id) {
        return storageService.shareInfo(id);
    }

    @PostMapping(path = "/{id}/access", consumes = MediaType.APPLICATION_JSON_VALUE)
    public AccessResponse access(@PathVariable String id, @RequestBody(required = false) AccessRequest body) {
        AccessRequest request = body == null ? new AccessRequest(null, null, null) : body;
        StorageService.AccessGrant grant = storageService.access(
                id, request.email(), request.password(), request.recipientToken());
        return new AccessResponse(grant.recipientToken(), grant.downloadsRemaining());
    }

    @GetMapping("/{id}/entries")
    public ArchiveContentsResponse entries(
            @PathVariable String id,
            @RequestHeader(value = OWNER_TOKEN_HEADER, required = false) String ownerToken,
            @RequestHeader(value = RECIPIENT_TOKEN_HEADER, required = false) String recipientToken) {
        return compressionService.listEntries(id, ownerToken, recipientToken);
    }

    @GetMapping("/{id}")
    public ResponseEntity<FileSystemResource> download(
            @PathVariable String id,
            @RequestHeader(value = OWNER_TOKEN_HEADER, required = false) String ownerToken,
            @RequestHeader(value = RECIPIENT_TOKEN_HEADER, required = false) String recipientToken) {
        StorageService.ActiveArchive archive = storageService.authorize(id, ownerToken, recipientToken, true);
        Path path = archive.path();
        FileSystemResource resource = new FileSystemResource(path);
        return ResponseEntity.ok()
                .contentType(ZIP)
                .contentLength(path.toFile().length())
                .header(HttpHeaders.CONTENT_DISPOSITION, contentDisposition(archive.metadata().filename()))
                .body(resource);
    }

    @DeleteMapping("/{id}")
    public ResponseEntity<Void> delete(
            @PathVariable String id,
            @RequestHeader(value = OWNER_TOKEN_HEADER, required = false) String ownerToken) {
        storageService.delete(id, ownerToken);
        return ResponseEntity.noContent().build();
    }

    static String contentDisposition(String filename) {
        String ascii = filename.replaceAll("[^\\x20-\\x7E]", "_");
        String encoded = URLEncoder.encode(filename, StandardCharsets.UTF_8).replace("+", "%20");
        return "attachment; filename=\"" + ascii + "\"; filename*=UTF-8''" + encoded;
    }
}
