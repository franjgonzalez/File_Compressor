package org.example.file_compressor.controller;

import org.example.file_compressor.service.MailService;
import org.example.file_compressor.service.StorageService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.mockito.ArgumentCaptor;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.MediaType;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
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
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.atLeastOnce;
import static org.mockito.Mockito.doNothing;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.multipart;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.forwardedUrl;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest
@AutoConfigureMockMvc
class FileControllerTest {

    @TempDir
    static Path tempDir;

    @DynamicPropertySource
    static void storageDirectory(DynamicPropertyRegistry registry) {
        registry.add("app.storage.directory", () -> tempDir.toString());
        registry.add("spring.task.scheduling.enabled", () -> "false");
        registry.add("app.mail.enabled", () -> "true");
    }

    @Autowired
    MockMvc mockMvc;

    @Autowired
    StorageService storageService;

    @MockitoBean
    MailService mailService;

    @BeforeEach
    void emptyStorage() throws Exception {
        when(mailService.enabled()).thenReturn(true);
        doNothing().when(mailService).sendTransferLink(anyString(), anyString(), anyString(), anyString());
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

        MvcResult compressResult = mockMvc.perform(multipart("/api/files/compress").file(notes).file(data)
                        .param("shareMode", "link")
                        .param("maxDownloadsPerPerson", "5"))
                .andExpect(status().isCreated())
                .andExpect(header().string("Location", org.hamcrest.Matchers.startsWith("/api/files/")))
                .andExpect(jsonPath("$.id").isNotEmpty())
                .andExpect(jsonPath("$.ownerToken").isNotEmpty())
                .andExpect(jsonPath("$.shareMode").value("link"))
                .andExpect(jsonPath("$.maxDownloadsPerPerson").value(5))
                .andReturn();

        Created created = created(compressResult);

        byte[] zipBytes = mockMvc.perform(get("/api/files/" + created.id())
                        .header(FileController.OWNER_TOKEN_HEADER, created.ownerToken()))
                .andExpect(status().isOk())
                .andExpect(content().contentType("application/zip"))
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
    void publicPrefixForwardsToTheRealRoute() throws Exception {
        mockMvc.perform(get("/file-compressor"))
                .andExpect(status().isOk())
                .andExpect(forwardedUrl("/"));
        mockMvc.perform(get("/file-compressor/"))
                .andExpect(status().isOk())
                .andExpect(forwardedUrl("/"));
        mockMvc.perform(get("/file-compressor/css/app.css"))
                .andExpect(status().isOk())
                .andExpect(forwardedUrl("/css/app.css"));
        mockMvc.perform(get("/file-compressor/api/mail/status"))
                .andExpect(status().isOk())
                .andExpect(forwardedUrl("/api/mail/status"));
        String id = UUID.randomUUID().toString();
        mockMvc.perform(get("/file-compressor/d/" + id))
                .andExpect(status().isOk())
                .andExpect(forwardedUrl("/d/" + id));
    }

    @Test
    void mailStatusReflectsConfiguration() throws Exception {
        when(mailService.enabled()).thenReturn(true);
        when(mailService.transport()).thenReturn("brevo-api");
        when(mailService.fromAddress()).thenReturn("sender@example.com");
        when(mailService.apiKeyConfigured()).thenReturn(true);
        when(mailService.smtpUsername()).thenReturn("login@smtp-brevo.com");
        when(mailService.smtpUsernameLooksLikeBrevo()).thenReturn(true);
        when(mailService.smtpPasswordSet()).thenReturn(false);
        mockMvc.perform(get("/api/mail/status"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.enabled").value(true))
                .andExpect(jsonPath("$.transport").value("brevo-api"))
                .andExpect(jsonPath("$.apiKeyConfigured").value(true));
        when(mailService.enabled()).thenReturn(false);
        mockMvc.perform(get("/api/mail/status"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.enabled").value(false));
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
        Created created = created(mockMvc.perform(multipart("/api/files/compress")
                        .file(sampleFile())
                        .param("filename", "informe")
                        .param("shareMode", "link")
                        .param("maxDownloadsPerPerson", "3"))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.filename").value("informe.zip"))
                .andReturn());

        mockMvc.perform(get("/api/files/" + created.id())
                        .header(FileController.OWNER_TOKEN_HEADER, created.ownerToken()))
                .andExpect(status().isOk())
                .andExpect(header().string(
                        "Content-Disposition",
                        org.hamcrest.Matchers.containsString("filename=\"informe.zip\"")));
    }

    @Test
    void compressRejectsUnsafeDownloadName() throws Exception {
        mockMvc.perform(multipart("/api/files/compress")
                        .file(sampleFile())
                        .param("filename", "in\"forme.zip"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error").value(org.hamcrest.Matchers.containsString("nombre del ZIP")));
    }

    @Test
    void compressRejectsDuplicateActiveDownloadName() throws Exception {
        mockMvc.perform(multipart("/api/files/compress")
                        .file(sampleFile())
                        .param("filename", "informe")
                        .param("shareMode", "link")
                        .param("maxDownloadsPerPerson", "3"))
                .andExpect(status().isCreated());

        mockMvc.perform(multipart("/api/files/compress")
                        .file(sampleFile())
                        .param("filename", "Informe.zip")
                        .param("shareMode", "link")
                        .param("maxDownloadsPerPerson", "3"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error").value(org.hamcrest.Matchers.containsString("Ya existe un envío activo")));
    }

    @Test
    void compressUsesRequestedExpiry() throws Exception {
        MvcResult result = mockMvc.perform(multipart("/api/files/compress")
                        .file(sampleFile())
                        .param("expiresIn", "PT1H")
                        .param("shareMode", "link")
                        .param("maxDownloadsPerPerson", "5"))
                .andExpect(status().isCreated())
                .andReturn();
        assertThat(lifetime(result)).isEqualTo(Duration.ofHours(1));
    }

    @Test
    void compressWithoutExpiryUsesDefaultTtl() throws Exception {
        MvcResult result = mockMvc.perform(multipart("/api/files/compress")
                        .file(sampleFile())
                        .param("shareMode", "link")
                        .param("maxDownloadsPerPerson", "5"))
                .andExpect(status().isCreated())
                .andReturn();
        assertThat(lifetime(result)).isEqualTo(Duration.ofHours(24));
    }

    @Test
    void compressRejectsExpiryOutOfRange() throws Exception {
        for (String expiresIn : new String[] {"PT4M59S", "P7DT1S", "-PT1H"}) {
            mockMvc.perform(multipart("/api/files/compress").file(sampleFile()).param("expiresIn", expiresIn)
                            .param("shareMode", "link").param("maxDownloadsPerPerson", "5"))
                    .andExpect(status().isBadRequest())
                    .andExpect(jsonPath("$.error").value("La caducidad debe estar entre 5 minutos y 7 días."));
        }
    }

    @Test
    void compressRejectsMalformedExpiry() throws Exception {
        mockMvc.perform(multipart("/api/files/compress").file(sampleFile()).param("expiresIn", "manana")
                        .param("shareMode", "link").param("maxDownloadsPerPerson", "5"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error").value(org.hamcrest.Matchers.startsWith("La caducidad debe ser una duración ISO-8601")));
    }

    @Test
    void linkAccessWithoutEmailOrPassword() throws Exception {
        Created created = compressSample(1, null);

        MvcResult access = mockMvc.perform(post("/api/files/" + created.id() + "/access")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.recipientToken").isNotEmpty())
                .andExpect(jsonPath("$.downloadsRemaining").value(1))
                .andReturn();
        String recipientToken = com.jayway.jsonpath.JsonPath.read(
                access.getResponse().getContentAsString(), "$.recipientToken");

        mockMvc.perform(get("/api/files/" + created.id() + "/entries")
                        .header(FileController.RECIPIENT_TOKEN_HEADER, recipientToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.entries[0].name").value("notes.txt"));

        mockMvc.perform(get("/api/files/" + created.id())
                        .header(FileController.RECIPIENT_TOKEN_HEADER, recipientToken))
                .andExpect(status().isOk());

        mockMvc.perform(get("/api/files/" + created.id())
                        .header(FileController.RECIPIENT_TOKEN_HEADER, recipientToken))
                .andExpect(status().isTooManyRequests())
                .andExpect(jsonPath("$.error").value(org.hamcrest.Matchers.containsString("agotado")));
    }

    @Test
    void passwordRequiredForAccessWithoutEmailOnLinkShare() throws Exception {
        Created created = compressSample(5, "secreta");

        mockMvc.perform(get("/api/files/" + created.id() + "/share-info"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.passwordRequired").value(true))
                .andExpect(jsonPath("$.shareMode").value("link"));

        mockMvc.perform(post("/api/files/" + created.id() + "/access")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"password\":\"mala\"}"))
                .andExpect(status().isUnauthorized());

        mockMvc.perform(post("/api/files/" + created.id() + "/access")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"password\":\"secreta\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.recipientToken").isNotEmpty());
    }

    @Test
    void emailShareSendsPersonalizedLinks() throws Exception {
        mockMvc.perform(multipart("/api/files/compress")
                        .file(sampleFile())
                        .param("shareMode", "email")
                        .param("emails", "ana@ejemplo.com, luis@ejemplo.com")
                        .param("maxDownloadsPerPerson", "2")
                        .param("filename", "paquete"))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.shareMode").value("email"))
                .andExpect(jsonPath("$.emailsSent").value(2));

        ArgumentCaptor<String> to = ArgumentCaptor.forClass(String.class);
        ArgumentCaptor<String> url = ArgumentCaptor.forClass(String.class);
        verify(mailService, atLeastOnce()).sendTransferLink(to.capture(), anyString(), url.capture(), anyString());
        assertThat(to.getAllValues()).containsExactlyInAnyOrder("ana@ejemplo.com", "luis@ejemplo.com");
        assertThat(url.getAllValues()).allMatch(u -> u.contains("/d/") && u.contains("?t="));
    }

    @Test
    void emailShareSurfacesMailFailure() throws Exception {
        org.mockito.Mockito.doThrow(new org.example.file_compressor.exception.InvalidUploadException(
                        "No se pudo enviar el correo. Revisa usuario, SMTP key y remitente en Brevo."))
                .when(mailService).sendTransferLink(anyString(), anyString(), anyString(), anyString());

        mockMvc.perform(multipart("/api/files/compress")
                        .file(sampleFile())
                        .param("shareMode", "email")
                        .param("emails", "ana@ejemplo.com")
                        .param("maxDownloadsPerPerson", "2"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error").value(org.hamcrest.Matchers.containsString("correo")));
    }

    @Test
    void emailShareRejectsUnknownEmail() throws Exception {
        Created created = created(mockMvc.perform(multipart("/api/files/compress")
                        .file(sampleFile())
                        .param("shareMode", "email")
                        .param("emails", "ana@ejemplo.com")
                        .param("maxDownloadsPerPerson", "2"))
                .andExpect(status().isCreated())
                .andReturn());

        mockMvc.perform(post("/api/files/" + created.id() + "/access")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"email\":\"otro@ejemplo.com\"}"))
                .andExpect(status().isForbidden());
    }

    @Test
    void entriesWithoutTokenReturns401() throws Exception {
        Created created = compressSample(5, null);
        mockMvc.perform(get("/api/files/" + created.id() + "/entries"))
                .andExpect(status().isUnauthorized());
    }

    @Test
    void deleteWithOwnerTokenRemovesArchive() throws Exception {
        Created created = compressSample(5, null);
        mockMvc.perform(delete("/api/files/" + created.id())
                        .header(FileController.OWNER_TOKEN_HEADER, created.ownerToken()))
                .andExpect(status().isNoContent());
        mockMvc.perform(get("/api/files/" + created.id() + "/share-info"))
                .andExpect(status().isNotFound());
    }

    @Test
    void deleteWithoutOwnerTokenReturns404() throws Exception {
        Created created = compressSample(5, null);
        mockMvc.perform(delete("/api/files/" + created.id()))
                .andExpect(status().isNotFound());
    }

    @Test
    void compressReturnsOwnerTokenOnceAndStoresOnlyHash() throws Exception {
        MvcResult result = mockMvc.perform(multipart("/api/files/compress").file(sampleFile())
                        .param("shareMode", "link").param("maxDownloadsPerPerson", "5"))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.ownerToken").isNotEmpty())
                .andReturn();
        String id = com.jayway.jsonpath.JsonPath.read(result.getResponse().getContentAsString(), "$.id");
        String ownerToken = com.jayway.jsonpath.JsonPath.read(result.getResponse().getContentAsString(), "$.ownerToken");
        String sidecar = Files.readString(tempDir.resolve(id + ".json"));
        assertThat(sidecar).contains("ownerTokenHash");
        assertThat(sidecar).doesNotContain(ownerToken);
    }

    @Test
    void downloadExpiredArchiveReturns410() throws Exception {
        Created created = compressSample(5, null);
        expire(created.id());
        mockMvc.perform(get("/api/files/" + created.id())
                        .header(FileController.OWNER_TOKEN_HEADER, created.ownerToken()))
                .andExpect(status().isGone());
    }

    @Test
    void deleteExpiredRemovesFilesFromDisk() throws Exception {
        Created created = compressSample(5, null);
        expire(created.id());
        assertThat(storageService.deleteExpired()).isEqualTo(1);
        mockMvc.perform(get("/api/files/" + created.id() + "/share-info"))
                .andExpect(status().isNotFound());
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

    private Created compressSample(int maxDownloads, String password) throws Exception {
        var request = multipart("/api/files/compress")
                .file(sampleFile())
                .param("shareMode", "link")
                .param("maxDownloadsPerPerson", String.valueOf(maxDownloads));
        if (password != null) {
            request = request.param("password", password);
        }
        return created(mockMvc.perform(request).andExpect(status().isCreated()).andReturn());
    }

    private static Created created(MvcResult result) throws Exception {
        String json = result.getResponse().getContentAsString();
        return new Created(
                com.jayway.jsonpath.JsonPath.read(json, "$.id"),
                com.jayway.jsonpath.JsonPath.read(json, "$.ownerToken"));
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

    private record Created(String id, String ownerToken) {
    }
}
