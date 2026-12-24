package com.hikmethankolay.template.file;

import com.hikmethankolay.template.common.ApiException;
import com.hikmethankolay.template.common.ProblemType;
import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.net.URI;
import java.time.Duration;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.DisposableBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnBooleanProperty;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;
import org.springframework.util.StringUtils;
import org.springframework.web.multipart.MultipartFile;
import software.amazon.awssdk.auth.credentials.AwsBasicCredentials;
import software.amazon.awssdk.auth.credentials.StaticCredentialsProvider;
import software.amazon.awssdk.core.checksums.RequestChecksumCalculation;
import software.amazon.awssdk.core.checksums.ResponseChecksumValidation;
import software.amazon.awssdk.core.exception.SdkException;
import software.amazon.awssdk.core.sync.RequestBody;
import software.amazon.awssdk.http.urlconnection.UrlConnectionHttpClient;
import software.amazon.awssdk.regions.Region;
import software.amazon.awssdk.services.s3.S3Client;
import software.amazon.awssdk.services.s3.S3ClientBuilder;

/**
 * The contents of uploaded files, in one bucket of Amazon S3 or an S3-compatible server. Exists only while
 * {@code app.files.enabled} is set. Creating it opens no connection, so an unreachable storage does not stop the start.
 */
@Component
@ConditionalOnBooleanProperty("app.files.enabled")
class FileStorage implements DisposableBean {

    /** Longest a call may take, retries included; far below {@link FileService#UPLOAD_GRACE}. */
    private static final Duration CALL_TIMEOUT = Duration.ofMinutes(2);

    private static final Logger log = LoggerFactory.getLogger(FileStorage.class);

    private final S3Client s3;

    private final String bucket;

    /**
     * Creates the client.
     *
     * @param properties the bucket, its server and the credentials
     */
    FileStorage(FileProperties properties) {
        this.bucket = properties.bucket();
        S3ClientBuilder builder = S3Client.builder()
                .httpClientBuilder(UrlConnectionHttpClient.builder()
                        .connectionTimeout(Duration.ofSeconds(5))
                        .socketTimeout(Duration.ofSeconds(30)))
                .overrideConfiguration(config -> config.apiCallTimeout(CALL_TIMEOUT))
                .region(Region.of(properties.region()))
                .credentialsProvider(StaticCredentialsProvider.create(
                        AwsBasicCredentials.create(properties.accessKey(), properties.secretKey())))
                // Several S3-compatible servers refuse the optional checksums the SDK adds by default.
                .requestChecksumCalculation(RequestChecksumCalculation.WHEN_REQUIRED)
                .responseChecksumValidation(ResponseChecksumValidation.WHEN_REQUIRED);
        if (StringUtils.hasText(properties.endpoint())) {
            // Path style: such servers rarely have a DNS name per bucket.
            builder.endpointOverride(URI.create(properties.endpoint())).forcePathStyle(true);
        }
        this.s3 = builder.build();
    }

    /**
     * Stores an uploaded file.
     *
     * @param key         the new object's key
     * @param contentType its media type
     * @param file        the upload
     * @throws ApiException 503 if the storage fails
     */
    void put(UUID key, String contentType, MultipartFile file) {
        try {
            // A provider, not a stream: the SDK opens the upload again for a retry.
            RequestBody body = RequestBody.fromContentProvider(() -> open(file), file.getSize(), contentType);
            s3.putObject(request -> request.bucket(bucket).key(key.toString()).contentType(contentType), body);
        } catch (SdkException ex) {
            throw unavailable("store", ex);
        }
    }

    /**
     * Opens a stored file.
     *
     * @param key the object's key
     * @return its contents; the caller closes the stream
     * @throws ApiException 503 if the storage fails or has no such object
     */
    InputStream get(UUID key) {
        try {
            return s3.getObject(request -> request.bucket(bucket).key(key.toString()));
        } catch (SdkException ex) {
            throw unavailable("read", ex);
        }
    }

    /**
     * Removes an object. Succeeds if there is none, so it can be repeated.
     *
     * @param key the object's key
     * @throws SdkException if the storage fails
     */
    void delete(UUID key) {
        s3.deleteObject(request -> request.bucket(bucket).key(key.toString()));
    }

    /** Closes the client's connections. */
    @Override
    public void destroy() {
        s3.close();
    }

    private static InputStream open(MultipartFile file) {
        try {
            return file.getInputStream();
        } catch (IOException ex) {
            throw new UncheckedIOException(ex);
        }
    }

    private static ApiException unavailable(String action, SdkException ex) {
        log.error("Could not {} a file in the object storage", action, ex);
        return new ApiException(
                HttpStatus.SERVICE_UNAVAILABLE,
                ProblemType.FILE_STORAGE_UNAVAILABLE,
                "The file storage is not available; try again later.");
    }
}
