package com.hikmethankolay.template.file;

import static org.assertj.core.api.Assertions.assertThat;

import com.hikmethankolay.template.IntegrationTest;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;

/** Multipart parsing and its size limit, which only a real Tomcat applies (MockMvc skips both). */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
class FileUploadLimitIntegrationTest extends IntegrationTest {

    @LocalServerPort
    private int port;

    @Test
    void anUploadOverTheLimitIsRefused() throws Exception {
        String token = registerAndLogin(uniqueUsername());

        HttpResponse<String> accepted = upload(token, 100 * 1024);
        assertThat(accepted.statusCode()).as(accepted.body()).isEqualTo(201);

        HttpResponse<String> refused = upload(token, 100 * 1024 + 1);
        assertThat(refused.statusCode()).as(refused.body()).isEqualTo(413);
        assertThat(refused.body()).contains("urn:problem:file-too-large");
    }

    private HttpResponse<String> upload(String token, int size) throws Exception {
        String body = "--b\r\nContent-Disposition: form-data; name=\"file\"; filename=\"a.pdf\"\r\n\r\n%PDF-"
                + "x".repeat(size - 5) + "\r\n--b--\r\n";
        try (HttpClient client = HttpClient.newHttpClient()) {
            return client.send(
                    HttpRequest.newBuilder(URI.create("http://localhost:" + port + "/api/v1/files"))
                            .header("Authorization", "Bearer " + token)
                            // Not honoured for uploads; it must not break them either.
                            .header("Idempotency-Key", "upload-" + size)
                            .header("Content-Type", "multipart/form-data; boundary=b")
                            .POST(HttpRequest.BodyPublishers.ofString(body))
                            .build(),
                    HttpResponse.BodyHandlers.ofString());
        }
    }
}
