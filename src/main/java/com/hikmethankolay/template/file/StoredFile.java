package com.hikmethankolay.template.file;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.PrePersist;
import jakarta.persistence.Table;
import java.time.Instant;
import java.util.UUID;

/**
 * A file uploaded by a user, mapped to the {@code stored_files} table created by {@code V25__stored_files.sql}. Its
 * contents are in the object storage. Never changed after the upload; deleting the row, also by deleting the user,
 * queues the stored object for removal through a database trigger.
 */
@Entity
@Table(name = "stored_files")
public class StoredFile {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "user_id", nullable = false, updatable = false)
    private Long userId;

    @Column(name = "object_key", nullable = false, updatable = false)
    private UUID objectKey;

    @Column(nullable = false, updatable = false)
    private String name;

    @Column(name = "content_type", nullable = false, updatable = false, length = 100)
    private String contentType;

    @Column(nullable = false, updatable = false)
    private long size;

    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;

    /** Constructor required by JPA. */
    protected StoredFile() {}

    /**
     * Creates a new, not yet persisted file.
     *
     * @param userId      id of the owner
     * @param objectKey   key of the contents in the storage
     * @param name        file name shown to the user
     * @param contentType media type recognized from the contents
     * @param size        size in bytes
     */
    public StoredFile(long userId, UUID objectKey, String name, String contentType, long size) {
        this.userId = userId;
        this.objectKey = objectKey;
        this.name = name;
        this.contentType = contentType;
        this.size = size;
    }

    /** Sets the upload time before the insert. */
    @PrePersist
    void onCreate() {
        createdAt = Instant.now();
    }

    /**
     * Returns the id.
     *
     * @return the database id, or {@code null} before the file is persisted
     */
    public Long getId() {
        return id;
    }

    /**
     * Returns the owner's id.
     *
     * @return the id of the user who uploaded the file
     */
    public Long getUserId() {
        return userId;
    }

    /**
     * Returns the key of the contents.
     *
     * @return the object's key in the storage
     */
    public UUID getObjectKey() {
        return objectKey;
    }

    /**
     * Returns the file name.
     *
     * @return the name, without a path or control characters
     */
    public String getName() {
        return name;
    }

    /**
     * Returns the media type.
     *
     * @return the type recognized from the contents
     */
    public String getContentType() {
        return contentType;
    }

    /**
     * Returns the size.
     *
     * @return the size in bytes
     */
    public long getSize() {
        return size;
    }

    /**
     * Returns the upload time.
     *
     * @return when the file was uploaded
     */
    public Instant getCreatedAt() {
        return createdAt;
    }
}
