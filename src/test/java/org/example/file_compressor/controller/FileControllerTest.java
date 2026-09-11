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
 * Pruebas de extremo a extremo del API y de que la UI se sirve en {@code /}.
 * <p>
 * El almacenamiento apunta a un {@link TempDir} para no escribir en {@code ./storage}
 * ni interferir entre ejecuciones. El directorio se vacía antes de cada test.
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
                .andExpect(header().string("Content-Disposition", "attachment; filename=\"" + id + ".zip\""))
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
    void indexPageIsServed() throws Exception {
        mockMvc.perform(get("/"))
                .andExpect(status().isOk())
                .andExpect(forwardedUrl("index.html"));
        mockMvc.perform(get("/index.html"))
                .andExpect(status().isOk())
                .andExpect(content().string(org.hamcrest.Matchers.containsString("Compresor de archivos")));
    }

    @Test
    void listIncludesCompressedArchive() throws Exception {
        String id = compressSample();

        mockMvc.perform(get("/api/files"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.items[0].id").value(id))
                .andExpect(jsonPath("$.items[0].expiresAt").isNotEmpty());
    }

    @Test
    void deleteRemovesArchive() throws Exception {
        String id = compressSample();

        mockMvc.perform(delete("/api/files/" + id))
                .andExpect(status().isNoContent());
        mockMvc.perform(get("/api/files/" + id))
                .andExpect(status().isNotFound());
        mockMvc.perform(get("/api/files"))
                .andExpect(jsonPath("$.items").isEmpty());
    }

    @Test
    void deleteUnknownIdReturns404() throws Exception {
        mockMvc.perform(delete("/api/files/" + UUID.randomUUID()))
                .andExpect(status().isNotFound());
    }

    @Test
    void downloadExpiredArchiveReturns410AndDropsFromList() throws Exception {
        String id = compressSample();
        expire(id);

        mockMvc.perform(get("/api/files/" + id))
                .andExpect(status().isGone())
                .andExpect(jsonPath("$.error").value(org.hamcrest.Matchers.startsWith("El archivo comprimido ha caducado:")));
        mockMvc.perform(get("/api/files"))
                .andExpect(jsonPath("$.items").isEmpty());
    }

    @Test
    void deleteExpiredRemovesFilesFromDisk() throws Exception {
        String id = compressSample();
        expire(id);

        assertThat(storageService.deleteExpired()).isEqualTo(1);
        mockMvc.perform(get("/api/files/" + id))
                .andExpect(status().isNotFound());
    }

    @Test
    void downloadUnknownIdReturns404() throws Exception {
        mockMvc.perform(get("/api/files/" + UUID.randomUUID()))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.error").value(org.hamcrest.Matchers.startsWith("No se encontró el archivo comprimido:")));
    }

    private String compressSample() throws Exception {
        MockMultipartFile notes = new MockMultipartFile(
                "files", "notes.txt", "text/plain", "hola".getBytes(StandardCharsets.UTF_8));
        MvcResult result = mockMvc.perform(multipart("/api/files/compress").file(notes))
                .andExpect(status().isCreated())
                .andReturn();
        return com.jayway.jsonpath.JsonPath.read(result.getResponse().getContentAsString(), "$.id");
    }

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
