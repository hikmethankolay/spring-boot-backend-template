package com.hikmethankolay.template.file.dto;

import com.hikmethankolay.template.file.StoredFile;
import io.swagger.v3.oas.annotations.media.Schema;
import java.time.Instant;

/**
 * Public representation of an uploaded file, without its contents.
 *
 * @param id          file id
 * @param name        file name
 * @param contentType media type recognized from the contents
 * @param size        size in bytes
 * @param createdAt   upload time (ISO-8601, UTC)
 */
@Schema(requiredProperties = {"id", "name", "contentType", "size", "createdAt"})
public record FileResponse(long id, String name, String contentType, long size, Instant createdAt) {

    /**
     * Maps an entity to its public representation.
     *
     * @param file the entity
     * @return the response body
     */
    public static FileResponse from(StoredFile file) {
        return new FileResponse(
                file.getId(), file.getName(), file.getContentType(), file.getSize(), file.getCreatedAt());
    }
}
