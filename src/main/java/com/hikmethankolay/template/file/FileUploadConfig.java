package com.hikmethankolay.template.file;

import jakarta.servlet.MultipartConfigElement;
import org.springframework.boot.autoconfigure.condition.ConditionalOnBooleanProperty;
import org.springframework.boot.servlet.MultipartConfigFactory;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.util.unit.DataSize;

/** Applies {@code app.files.max-size} to multipart requests while files are enabled. */
@Configuration(proxyBeanMethods = false)
@ConditionalOnBooleanProperty("app.files.enabled")
class FileUploadConfig {

    /** Room for the part headers and boundaries around the one file of an upload. */
    private static final DataSize OVERHEAD = DataSize.ofKilobytes(16);

    /** Creates the configuration; Spring instantiates it. */
    FileUploadConfig() {
        // Nothing to initialise.
    }

    /**
     * Limits multipart requests, so Tomcat stops reading an upload that is too large. Replaces Spring Boot's
     * {@code spring.servlet.multipart} settings.
     *
     * @param properties the largest file accepted
     * @return the limits
     */
    @Bean
    MultipartConfigElement multipartConfigElement(FileProperties properties) {
        MultipartConfigFactory factory = new MultipartConfigFactory();
        factory.setMaxFileSize(properties.maxSize());
        factory.setMaxRequestSize(DataSize.ofBytes(properties.maxSize().toBytes() + OVERHEAD.toBytes()));
        return factory.createMultipartConfig();
    }
}
