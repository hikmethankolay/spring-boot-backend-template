package com.hikmethankolay.template.file;

import jakarta.validation.constraints.AssertTrue;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Positive;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.util.StringUtils;
import org.springframework.util.unit.DataSize;
import org.springframework.validation.annotation.Validated;

/**
 * Settings of file uploads ({@code app.files}).
 *
 * @param enabled    {@code false} refuses the file endpoints and never contacts the storage
 * @param maxSize    largest file accepted
 * @param maxPerUser how many files a user may have; times {@code maxSize}, the most one user can store
 * @param endpoint   URL of an S3-compatible server, or empty for Amazon S3
 * @param region     region of the bucket; most other servers accept any value
 * @param bucket     the bucket, which must exist and must not be public. Required while files are enabled
 * @param accessKey  access key id. Required while files are enabled
 * @param secretKey  secret access key. Required while files are enabled
 */
@Validated
@ConfigurationProperties(prefix = "app.files")
public record FileProperties(
        boolean enabled,
        @NotNull DataSize maxSize,
        @Positive int maxPerUser,
        String endpoint,
        @NotNull String region,
        String bucket,
        String accessKey,
        String secretKey) {

    /**
     * Requires the bucket and its credentials while files are enabled.
     *
     * @return {@code false} if files are enabled and one of them is missing
     */
    @AssertTrue(message = "S3_BUCKET, S3_ACCESS_KEY and S3_SECRET_KEY must be set while files are enabled")
    public boolean isStorageConfigured() {
        return !enabled
                || (StringUtils.hasText(bucket) && StringUtils.hasText(accessKey) && StringUtils.hasText(secretKey));
    }

    /**
     * Requires a positive size, because the servlet container reads zero and less as "no limit".
     *
     * @return {@code false} if the size is zero or negative
     */
    @AssertTrue(message = "FILES_MAX_SIZE must be positive")
    public boolean isMaxSizePositive() {
        return maxSize == null || maxSize.toBytes() > 0;
    }
}
