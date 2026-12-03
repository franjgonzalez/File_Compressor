package org.example.file_compressor.controller;

import org.example.file_compressor.service.StorageService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;

import java.io.ByteArrayInputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.time.Instant;
import java.util.HashMap;
import java.util.Map;
import java.util.UUID;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.multipart;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.forwardedUrl;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * Pruebas HTTP del API y de que {@code /} sirve la UI.
 * <p>
 * {@link DynamicPropertySource} apunta el almacenamiento a un {@link TempDir} y
 * desactiva el job de limpieza, para no tocar {@code ./storage} ni borrar
 * caducados mientras corre Surefire. {@code emptyStorage} aísla cada método:
 * el contexto de Spring se reutiliza y el directorio es el mismo para toda la clase.
 * <p>
 * En Spring Boot 4, {@code @AutoConfigureMockMvc} está en
 * {@code org.springframework.boot.webmvc.test.autoconfigure}.
 */
@SpringBootTest
@AutoConfigureMockMvc
class FileControllerTest {

    @TempDir
    static Path tempDir;

    @DynamicPropertySource
    static void storageDirectory(DynamicPropertyRegistry registry) {
        registry.add("app.storage.directory", () -> tempDir.toString());
        registry.add("spring.task.scheduling.enabled", () -> "false");
    }

    @Autowired
    MockMvc mockMvc;

    @Autowired
    StorageService storageService;

    @BeforeEach
    void emptyStorage() throws Exception {
        try (var stream = Files.list(tempDir)) {
            for (Path path : stream.toList()) {
                Files.deleteIfExists(path);
            }
        }
    }

    @Test
    void compressThenDownloadZip() throws Exception {
        MockMultipartFile notes = new MockMultipartFile(
                "files", "notes.txt", "text/plain", "hola".getBytes(StandardCharsets.UTF_8));
        MockMultipartFile data = new MockMultipartFile(
                "files", "data.csv", "text/csv", "a,b".getBytes(StandardCharsets.UTF_8));

        MvcResult compressResult = mockMvc.perform(multipart("/api/files/compress").file(notes).file(data))
                .andExpect(status().isCreated())
                .andExpect(header().string("Location", org.hamcrest.Matchers.startsWith("/api/files/")))
                .andExpect(jsonPath("$.id").isNotEmpty())
                .andExpect(jsonPath("$.filename").value(org.hamcrest.Matchers.endsWith(".zip")))
                .andExpect(jsonPath("$.sizeBytes").isNumber())
                .andExpect(jsonPath("$.createdAt").isNotEmpty())
                .andExpect(jsonPath("$.expiresAt").isNotEmpty())
                .andReturn();

        String id = com.jayway.jsonpath.JsonPath.read(compressResult.getResponse().getContentAsString(), "$.id");

        byte[] zipBytes = mockMvc.perform(get("/api/files/" + id))
                .andExpect(status().isOk())
                .andExpect(content().contentType("application/zip"))
                .andExpect(header().string(
                        "Content-Disposition",
                        org.hamcrest.Matchers.containsString("filename=\"" + id + ".zip\"")))
                .andReturn()
                .getResponse()
                .getContentAsByteArray();

        Map<String, String> entries = readZip(zipBytes);
        assertThat(entries).containsOnlyKeys("notes.txt", "data.csv");
        assertThat(entries.get("notes.txt")).isEqualTo("hola");
        assertThat(entries.get("data.csv")).isEqualTo("a,b");
    }

    @Test
    void compressWithoutFilesReturns400() throws Exception {
        mockMvc.perform(multipart("/api/files/compress"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error").value("Debes enviar al menos un archivo."));
    }

    @Test
    void compressEmptyFileReturns400() throws Exception {
        MockMultipartFile empty = new MockMultipartFile("files", "empty.txt", "text/plain", new byte[0]);

        mockMvc.perform(multipart("/api/files/compress").file(empty))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error").value("No se permiten archivos vacíos."));
    }

    @Test
    void healthEndpointIsUp() throws Exception {
        mockMvc.perform(get("/actuator/health"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("UP"));
    }

    @Test
    void indexPageIsServed() throws Exception {
        mockMvc.perform(get("/"))
                .andExpect(status().isOk())
                .andExpect(forwardedUrl("index.html"));
        mockMvc.perform(get("/index.html"))
                .andExpect(status().isOk())
                .andExpect(content().string(org.hamcrest.Matchers.containsString("Compresor de archivos")))
                .andExpect(content().string(org.hamcrest.Matchers.containsString("Nombre del ZIP")));
    }

    @Test
    void compressUsesRequestedDownloadName() throws Exception {
        MockMultipartFile notes = new MockMultipartFile(
                "files", "notes.txt", "text/plain", "hola".getBytes(StandardCharsets.UTF_8));

        MvcResult result = mockMvc.perform(multipart("/api/files/compress")
                        .file(notes)
                        .param("filename", "informe"))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.filename").value("informe.zip"))
                .andReturn();

        String id = com.jayway.jsonpath.JsonPath.read(result.getResponse().getContentAsString(), "$.id");
        mockMvc.perform(get("/api/files/" + id))
                .andExpect(status().isOk())
                .andExpect(header().string(
                        "Content-Disposition",
                        org.hamcrest.Matchers.allOf(
                                org.hamcrest.Matchers.containsString("filename=\"informe.zip\""),
                                org.hamcrest.Matchers.containsString("filename*=UTF-8''informe.zip"))));
    }

    @Test
    void compressRejectsUnsafeDownloadName() throws Exception {
        MockMultipartFile notes = new MockMultipartFile(
                "files", "notes.txt", "text/plain", "hola".getBytes(StandardCharsets.UTF_8));

        mockMvc.perform(multipart("/api/files/compress")
                        .file(notes)
                        .param("filename", "in\"forme.zip"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error").value(org.hamcrest.Matchers.containsString("nombre del ZIP")));
    }

    @Test
    void compressUsesRequestedExpiry() throws Exception {
        MvcResult result = mockMvc.perform(multipart("/api/files/compress")
                        .file(sampleFile())
                        .param("expiresIn", "PT1H"))
                .andExpect(status().isCreated())
                .andReturn();

        assertThat(lifetime(result)).isEqualTo(Duration.ofHours(1));
    }

    @Test
    void compressWithoutExpiryUsesDefaultTtl() throws Exception {
        MvcResult result = mockMvc.perform(multipart("/api/files/compress").file(sampleFile()))
                .andExpect(status().isCreated())
                .andReturn();

        assertThat(lifetime(result)).isEqualTo(Duration.ofHours(24));
    }

    @Test
    void compressAcceptsExpiryAtBothLimits() throws Exception {
        mockMvc.perform(multipart("/api/files/compress").file(sampleFile()).param("expiresIn", "PT5M"))
                .andExpect(status().isCreated());
        mockMvc.perform(multipart("/api/files/compress").file(sampleFile()).param("expiresIn", "P7D"))
                .andExpect(status().isCreated());
    }

    @Test
    void compressRejectsExpiryOutOfRange() throws Exception {
        for (String expiresIn : new String[] {"PT4M59S", "P7DT1S", "-PT1H"}) {
            mockMvc.perform(multipart("/api/files/compress").file(sampleFile()).param("expiresIn", expiresIn))
                    .andExpect(status().isBadRequest())
                    .andExpect(jsonPath("$.error").value("La caducidad debe estar entre 5 minutos y 7 días."));
        }
        try (var stream = Files.list(tempDir)) {
            assertThat(stream).isEmpty();
        }
    }

    @Test
    void compressRejectsMalformedExpiry() throws Exception {
        mockMvc.perform(multipart("/api/files/compress").file(sampleFile()).param("expiresIn", "mañana"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error").value(org.hamcrest.Matchers.startsWith("La caducidad debe ser una duración ISO-8601")));
    }

    @Test
    void entriesListsPackedFiles() throws Exception {
        MockMultipartFile notes = new MockMultipartFile(
                "files", "notes.txt", "text/plain", "hola".getBytes(StandardCharsets.UTF_8));
        MockMultipartFile data = new MockMultipartFile(
                "files", "data.csv", "text/csv", "a,b".getBytes(StandardCharsets.UTF_8));

        MvcResult result = mockMvc.perform(multipart("/api/files/compress").file(notes).file(data))
                .andExpect(status().isCreated())
                .andReturn();
        String id = com.jayway.jsonpath.JsonPath.read(result.getResponse().getContentAsString(), "$.id");
        long sizeBytes = ((Number) com.jayway.jsonpath.JsonPath.read(
                result.getResponse().getContentAsString(), "$.sizeBytes")).longValue();
        String expiresAt = com.jayway.jsonpath.JsonPath.read(
                result.getResponse().getContentAsString(), "$.expiresAt");

        mockMvc.perform(get("/api/files/" + id + "/entries"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.id").value(id))
                .andExpect(jsonPath("$.sizeBytes").value(sizeBytes))
                .andExpect(jsonPath("$.expiresAt").value(expiresAt))
                .andExpect(jsonPath("$.entries[0].name").value("notes.txt"))
                .andExpect(jsonPath("$.entries[0].sizeBytes").value(4))
                .andExpect(jsonPath("$.entries[1].name").value("data.csv"))
                .andExpect(jsonPath("$.entries[1].sizeBytes").value(3));
    }

    @Test
    void entriesUnknownIdReturns404() throws Exception {
        mockMvc.perform(get("/api/files/" + UUID.randomUUID() + "/entries"))
                .andExpect(status().isNotFound());
    }

    @Test
    void entriesExpiredArchiveReturns410() throws Exception {
        Created sample = compressSample();
        expire(sample.id());

        mockMvc.perform(get("/api/files/" + sample.id() + "/entries"))
                .andExpect(status().isGone());
    }

    @Test
    void compressReturnsOwnerTokenOnceAndStoresOnlyHash() throws Exception {
        MvcResult result = mockMvc.perform(multipart("/api/files/compress").file(sampleFile()))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.ownerToken").isNotEmpty())
                .andReturn();

        String id = com.jayway.jsonpath.JsonPath.read(result.getResponse().getContentAsString(), "$.id");
        String ownerToken = com.jayway.jsonpath.JsonPath.read(
                result.getResponse().getContentAsString(), "$.ownerToken");
        String sidecar = Files.readString(tempDir.resolve(id + ".json"));
        assertThat(sidecar).contains("ownerTokenHash");
        assertThat(sidecar).doesNotContain(ownerToken);
    }

    @Test
    void listEndpointIsGone() throws Exception {
        compressSample();
        mockMvc.perform(get("/api/files")).andExpect(status().isNotFound());
    }

    @Test
    void deleteWithOwnerTokenRemovesArchive() throws Exception {
        Created sample = compressSample();

        mockMvc.perform(delete("/api/files/" + sample.id())
                        .header(FileController.OWNER_TOKEN_HEADER, sample.ownerToken()))
                .andExpect(status().isNoContent());
        mockMvc.perform(get("/api/files/" + sample.id()))
                .andExpect(status().isNotFound());
    }

    @Test
    void deleteWithoutOwnerTokenReturns404() throws Exception {
        Created sample = compressSample();

        mockMvc.perform(delete("/api/files/" + sample.id()))
                .andExpect(status().isNotFound());
        mockMvc.perform(get("/api/files/" + sample.id()))
                .andExpect(status().isOk());
    }

    @Test
    void deleteWithWrongOwnerTokenReturns404() throws Exception {
        Created sample = compressSample();

        mockMvc.perform(delete("/api/files/" + sample.id())
                        .header(FileController.OWNER_TOKEN_HEADER, "token-incorrecto"))
                .andExpect(status().isNotFound());
        mockMvc.perform(get("/api/files/" + sample.id()))
                .andExpect(status().isOk());
    }

    @Test
    void deleteUnknownIdReturns404() throws Exception {
        mockMvc.perform(delete("/api/files/" + UUID.randomUUID())
                        .header(FileController.OWNER_TOKEN_HEADER, "cualquier-token"))
                .andExpect(status().isNotFound());
    }

    @Test
    void downloadExpiredArchiveReturns410() throws Exception {
        Created sample = compressSample();
        expire(sample.id());

        mockMvc.perform(get("/api/files/" + sample.id()))
                .andExpect(status().isGone())
                .andExpect(jsonPath("$.error").value(org.hamcrest.Matchers.startsWith("El archivo comprimido ha caducado:")));
    }

    @Test
    void deleteExpiredRemovesFilesFromDisk() throws Exception {
        Created sample = compressSample();
        expire(sample.id());

        assertThat(storageService.deleteExpired()).isEqualTo(1);
        mockMvc.perform(get("/api/files/" + sample.id()))
                .andExpect(status().isNotFound());
    }

    @Test
    void downloadUnknownIdReturns404() throws Exception {
        mockMvc.perform(get("/api/files/" + UUID.randomUUID()))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.error").value(org.hamcrest.Matchers.startsWith("No se encontró el archivo comprimido:")));
    }

    @Test
    void sharePageIsServed() throws Exception {
        String id = UUID.randomUUID().toString();
        mockMvc.perform(get("/d/" + id))
                .andExpect(status().isOk())
                .andExpect(forwardedUrl("/download.html"));
        mockMvc.perform(get("/download.html"))
                .andExpect(status().isOk())
                .andExpect(content().string(org.hamcrest.Matchers.containsString("download.js")))
                .andExpect(content().string(org.hamcrest.Matchers.containsString("Descargar ZIP")));
    }

    private static MockMultipartFile sampleFile() {
        return new MockMultipartFile(
                "files", "notes.txt", "text/plain", "hola".getBytes(StandardCharsets.UTF_8));
    }

    private static Duration lifetime(MvcResult result) throws Exception {
        String json = result.getResponse().getContentAsString();
        return Duration.between(
                Instant.parse(com.jayway.jsonpath.JsonPath.read(json, "$.createdAt")),
                Instant.parse(com.jayway.jsonpath.JsonPath.read(json, "$.expiresAt")));
    }

    private Created compressSample() throws Exception {
        MvcResult result = mockMvc.perform(multipart("/api/files/compress").file(sampleFile()))
                .andExpect(status().isCreated())
                .andReturn();
        String json = result.getResponse().getContentAsString();
        return new Created(
                com.jayway.jsonpath.JsonPath.read(json, "$.id"),
                com.jayway.jsonpath.JsonPath.read(json, "$.ownerToken"));
    }

    private record Created(String id, String ownerToken) {
    }

    /**
     * Caduca un ZIP reescribiendo {@code expiresAt} en el sidecar.
     * Evita esperar el TTL real o mockear el {@code Clock} en toda la clase.
     */
    private void expire(String id) throws Exception {
        Path meta = tempDir.resolve(id + ".json");
        String json = Files.readString(meta);
        String expired = json.replaceAll(
                "\"expiresAt\"\\s*:\\s*\"[^\"]+\"",
                "\"expiresAt\":\"2000-01-01T00:00:00Z\"");
        Files.writeString(meta, expired);
    }

    private static Map<String, String> readZip(byte[] zipBytes) throws Exception {
        Map<String, String> entries = new HashMap<>();
        try (ZipInputStream zip = new ZipInputStream(new ByteArrayInputStream(zipBytes))) {
            ZipEntry entry;
            while ((entry = zip.getNextEntry()) != null) {
                entries.put(entry.getName(), new String(zip.readAllBytes(), StandardCharsets.UTF_8));
            }
        }
        return entries;
    }
}
