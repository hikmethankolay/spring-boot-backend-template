package com.hikmethankolay.template.file;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.multipart;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.hikmethankolay.template.IntegrationTest;
import com.hikmethankolay.template.common.ApiException;
import com.jayway.jsonpath.JsonPath;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.support.StaticListableBeanFactory;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.test.web.servlet.ResultActions;
import software.amazon.awssdk.core.exception.SdkClientException;

/** Uploads, downloads and deletions against a real S3-compatible server. */
class FileIntegrationTest extends IntegrationTest {

    private static final byte[] PDF = "%PDF-1.7 hello".getBytes(StandardCharsets.US_ASCII);

    @Autowired
    private JdbcTemplate jdbc;

    @Autowired
    private FileStorage storage;

    @Autowired
    private FileService files;

    @Autowired
    private FileCleanup cleanup;

    @Test
    void uploadsListsDownloadsAndDeletes() throws Exception {
        String token = registerAndLogin(uniqueUsername());

        String body = upload(token, "../Rapor ş.pdf", PDF)
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.name").value("Rapor ş.pdf"))
                // Recognized from the contents, not from what the client claims (text/html).
                .andExpect(jsonPath("$.contentType").value("application/pdf"))
                .andExpect(jsonPath("$.size").value(PDF.length))
                .andReturn()
                .getResponse()
                .getContentAsString();
        int id = JsonPath.read(body, "$.id");

        mockMvc.perform(get("/api/v1/files").with(bearer(token)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.page.totalElements").value(1))
                .andExpect(jsonPath("$.content[0].id").value(id));
        mockMvc.perform(get("/api/v1/files/{id}", id).with(bearer(token)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.objectKey").doesNotExist());
        mockMvc.perform(get("/api/v1/files/{id}/content", id).with(bearer(token)))
                .andExpect(status().isOk())
                .andExpect(content().bytes(PDF))
                .andExpect(content().contentType(MediaType.APPLICATION_OCTET_STREAM))
                .andExpect(header().longValue("Content-Length", PDF.length))
                .andExpect(header().string("X-Content-Type-Options", "nosniff"))
                .andExpect(header().string(
                                "Content-Disposition", org.hamcrest.Matchers.startsWith("attachment; filename")));
        mockMvc.perform(get("/api/v1/users/me/export").with(bearer(token)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.related.files[0].name").value("Rapor ş.pdf"));

        UUID key = objectKey(id);
        mockMvc.perform(delete("/api/v1/files/{id}", id).with(bearer(token))).andExpect(status().isNoContent());
        mockMvc.perform(get("/api/v1/files/{id}", id).with(bearer(token))).andExpect(status().isNotFound());
        cleanup.removeDue();
        assertRemoved(key);
    }

    @Test
    void otherUsersFilesLookMissing() throws Exception {
        long id = files.upload(register(uniqueUsername()), file("a.pdf", PDF)).id();
        String stranger = registerAndLogin(uniqueUsername());

        mockMvc.perform(get("/api/v1/files/{id}", id).with(bearer(stranger))).andExpect(status().isNotFound());
        mockMvc.perform(get("/api/v1/files/{id}/content", id).with(bearer(stranger)))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.type").value("urn:problem:file-not-found"));
        mockMvc.perform(delete("/api/v1/files/{id}", id).with(bearer(stranger))).andExpect(status().isNotFound());
        mockMvc.perform(get("/api/v1/files/{id}", id)).andExpect(status().isUnauthorized());
        assertThat(objectKey(id)).isNotNull();
    }

    @Test
    void otherTypesAreRefusedWhateverTheClientClaims() throws Exception {
        String token = registerAndLogin(uniqueUsername());
        mockMvc.perform(multipart("/api/v1/files")
                        .file(new MockMultipartFile(
                                "file", "a.png", "image/png", "<script>".getBytes(StandardCharsets.US_ASCII)))
                        .with(bearer(token)))
                .andExpect(status().isUnsupportedMediaType())
                .andExpect(jsonPath("$.type").value("urn:problem:file-type-not-allowed"));
        mockMvc.perform(multipart("/api/v1/files").with(bearer(token))).andExpect(status().isBadRequest());
    }

    @Test
    void aWebpImageIsAcceptedButNotAnotherRiffFile() throws Exception {
        String token = registerAndLogin(uniqueUsername());
        upload(token, "a.webp", "RIFF1234WEBPVP8 ".getBytes(StandardCharsets.US_ASCII))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.contentType").value("image/webp"));
        upload(token, "a.webp", "RIFF1234WAVEfmt ".getBytes(StandardCharsets.US_ASCII))
                .andExpect(status().isUnsupportedMediaType());
    }

    @Test
    void concurrentUploadsStayWithinTheLimit() throws Exception {
        long userId = register(uniqueUsername());
        Callable<Boolean> upload = () -> {
            try {
                files.upload(userId, file("a.pdf", PDF));
                return true;
            } catch (ApiException ex) {
                assertThat(ex.getStatusCode().value()).isEqualTo(409);
                return false;
            }
        };
        int stored = 0;
        try (ExecutorService threads = Executors.newFixedThreadPool(6)) {
            for (Future<Boolean> result : threads.invokeAll(List.of(upload, upload, upload, upload, upload, upload))) {
                stored += result.get() ? 1 : 0;
            }
        }
        assertThat(stored).isEqualTo(3);
        assertThat(jdbc.queryForObject("select count(*) from stored_files where user_id = ?", Integer.class, userId))
                .isEqualTo(3);
    }

    @Test
    void deletingTheAccountRemovesItsObjectsEvenAfterAnOutage() throws Exception {
        String username = uniqueUsername();
        long userId = register(username);
        UUID key = objectKey(files.upload(userId, file("a.pdf", PDF)).id());
        mockMvc.perform(delete("/api/v1/users/me")
                        .with(bearer(login(username, PASSWORD)))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(json("""
                                {"password":"%s"}""", PASSWORD)))
                .andExpect(status().isNoContent());

        // Only this object is due, so the failing run cannot pick another one.
        jdbc.update("update file_deletions set delete_after = now() - interval '1 day' where object_key = ?", key);
        FileStorage down = mock(FileStorage.class);
        doThrow(SdkClientException.create("down")).when(down).delete(any());
        StaticListableBeanFactory beans = new StaticListableBeanFactory();
        beans.addBean("storage", down);
        new FileCleanup(jdbc, beans.getBeanProvider(FileStorage.class)).removeDue();
        assertThat(jdbc.queryForObject(
                        "select delete_after > now() from file_deletions where object_key = ?", Boolean.class, key))
                .isTrue();

        jdbc.update("update file_deletions set delete_after = now() where object_key = ?", key);
        cleanup.removeDue();
        assertRemoved(key);
    }

    @Test
    void anUploadThatIsNeverSavedIsQueuedForRemoval() {
        // No such user: the row is refused after the object was stored.
        assertThatThrownBy(() -> files.upload(-1, file("a.pdf", PDF)))
                .isInstanceOf(org.springframework.dao.DataIntegrityViolationException.class);
        assertThat(jdbc.queryForObject(
                        "select count(*) from file_deletions where delete_after > now() + interval '50 minutes'",
                        Integer.class))
                .isPositive();
    }

    private ResultActions upload(String token, String name, byte[] contents) throws Exception {
        return mockMvc.perform(
                multipart("/api/v1/files").file(file(name, contents)).with(bearer(token)));
    }

    private static MockMultipartFile file(String name, byte[] contents) {
        return new MockMultipartFile("file", name, "text/html", contents);
    }

    private UUID objectKey(long id) {
        return jdbc.queryForObject("select object_key from stored_files where id = ?", UUID.class, id);
    }

    private void assertRemoved(UUID key) {
        assertThat(jdbc.queryForObject("select count(*) from file_deletions where object_key = ?", Integer.class, key))
                .isZero();
        assertThatThrownBy(() -> storage.get(key))
                .isInstanceOfSatisfying(
                        ApiException.class,
                        ex -> assertThat(ex.getStatusCode().value()).isEqualTo(503));
    }
}
