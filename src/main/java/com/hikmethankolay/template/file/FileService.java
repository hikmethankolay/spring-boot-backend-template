package com.hikmethankolay.template.file;

import com.hikmethankolay.template.audit.AuditEvent;
import com.hikmethankolay.template.audit.AuditLog;
import com.hikmethankolay.template.common.ApiException;
import com.hikmethankolay.template.common.ProblemType;
import com.hikmethankolay.template.common.SortAllowList;
import com.hikmethankolay.template.file.dto.FileResponse;
import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.time.Duration;
import java.util.List;
import java.util.UUID;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.multipart.MultipartFile;

/**
 * Files of the calling user. Every method takes the caller's id and only ever touches that user's files: a file of
 * someone else is reported as missing (404), so ids of other users' files cannot be probed.
 *
 * <p>Uploads and downloads talk to the storage outside a transaction, so a slow storage or client holds no database
 * connection.</p>
 */
@Service
public class FileService {

    /** Properties the file list can be sorted by: all of them are visible in {@link FileResponse}. */
    public static final String SORTABLE_PROPERTIES = "id, name, contentType, size, createdAt";

    /** How long an upload may take between storing the object and saving its row. */
    static final Duration UPLOAD_GRACE = Duration.ofHours(1);

    private static final SortAllowList SORTING = new SortAllowList(List.of(SORTABLE_PROPERTIES.split(", ")));

    private static final int MAX_NAME_LENGTH = 255;

    private final StoredFileRepository files;

    private final ObjectProvider<FileStorage> storage;

    private final FileProperties properties;

    private final JdbcTemplate jdbc;

    private final TransactionTemplate transaction;

    private final AuditLog audit;

    /**
     * Creates the service.
     *
     * @param files        file data access
     * @param storage      the contents; none while files are disabled
     * @param properties   the per-user file limit
     * @param jdbc         queues stored objects for removal
     * @param transactions saves an upload after its contents are stored
     * @param audit        records uploads and deletions
     */
    FileService(
            StoredFileRepository files,
            ObjectProvider<FileStorage> storage,
            FileProperties properties,
            JdbcTemplate jdbc,
            PlatformTransactionManager transactions,
            AuditLog audit) {
        this.files = files;
        this.storage = storage;
        this.properties = properties;
        this.jdbc = jdbc;
        this.transaction = new TransactionTemplate(transactions);
        this.audit = audit;
    }

    /**
     * Lists the caller's files page by page.
     *
     * @param userId   the caller
     * @param pageable page, size and sort order
     * @return the requested page
     * @throws ApiException 400 if the sort property is not in {@link #SORTABLE_PROPERTIES}, 403 if files are disabled
     */
    @Transactional(readOnly = true)
    public Page<FileResponse> list(long userId, Pageable pageable) {
        storage();
        SORTING.check(pageable);
        return files.findAllByUserId(userId, pageable).map(FileResponse::from);
    }

    /**
     * Stores a file for the caller.
     *
     * @param userId the caller
     * @param upload the file; its size was limited while it was received ({@code FileUploadConfig})
     * @return the stored file
     * @throws ApiException 403 if files are disabled, 409 if the caller already has {@code app.files.max-per-user}
     *                      files, 415 if the type is not accepted, 503 if the storage fails
     */
    public FileResponse upload(long userId, MultipartFile upload) {
        FileStorage contents = storage();
        String contentType = contentType(upload);
        checkLimit(userId);
        UUID key = UUID.randomUUID();
        // Queued for removal before it exists: if anything below fails, or the process dies, FileCleanup removes the
        // object. Saving the row takes it off the queue.
        jdbc.update(
                "insert into file_deletions (object_key, delete_after) values (?, now() + make_interval(secs => ?))",
                key,
                UPLOAD_GRACE.toSeconds());
        contents.put(key, contentType, upload);
        return transaction.execute(status -> {
            files.lockUser(userId);
            checkLimit(userId); // Again, now that concurrent uploads wait for the lock.
            jdbc.update("delete from file_deletions where object_key = ?", key);
            StoredFile file = files.save(new StoredFile(
                    userId, key, cleanName(upload.getOriginalFilename()), contentType, upload.getSize()));
            audit.record(
                    AuditEvent.FILE_UPLOADED,
                    userId,
                    "fileId",
                    file.getId(),
                    "contentType",
                    contentType,
                    "size",
                    file.getSize());
            return FileResponse.from(file);
        });
    }

    /**
     * Returns one of the caller's files, without its contents.
     *
     * @param userId the caller
     * @param id     file id
     * @return the file
     * @throws ApiException 403 if files are disabled, 404 if the caller has no file with this id
     */
    @Transactional(readOnly = true)
    public FileResponse get(long userId, long id) {
        storage();
        return FileResponse.from(findFile(userId, id));
    }

    /**
     * Opens one of the caller's files.
     *
     * @param userId the caller
     * @param id     file id
     * @return the file and its contents; the caller closes the stream
     * @throws ApiException 403 if files are disabled, 404 if the caller has no file with this id, 503 if the storage
     *                      fails
     */
    public Download download(long userId, long id) {
        FileStorage contents = storage();
        StoredFile file = findFile(userId, id);
        return new Download(FileResponse.from(file), contents.get(file.getObjectKey()));
    }

    /**
     * Deletes one of the caller's files. A database trigger queues its contents, which {@link FileCleanup} removes.
     *
     * @param userId the caller
     * @param id     file id
     * @throws ApiException 403 if files are disabled, 404 if the caller has no file with this id
     */
    @Transactional
    public void delete(long userId, long id) {
        storage();
        files.delete(findFile(userId, id));
        audit.record(AuditEvent.FILE_DELETED, userId, "fileId", id);
    }

    /**
     * Lists every file of a user, for the personal data export. Also works while files are disabled.
     *
     * @param userId the user
     * @return the files without their contents, oldest first
     */
    @Transactional(readOnly = true)
    public List<FileResponse> export(long userId) {
        return files.findAllByUserIdOrderByIdAsc(userId).stream()
                .map(FileResponse::from)
                .toList();
    }

    private FileStorage storage() {
        FileStorage contents = storage.getIfAvailable();
        if (contents == null) {
            throw new ApiException(
                    HttpStatus.FORBIDDEN, ProblemType.FILES_DISABLED, "File uploads are turned off on this server.");
        }
        return contents;
    }

    private StoredFile findFile(long userId, long id) {
        return files.findByIdAndUserId(id, userId)
                .orElseThrow(() -> ApiException.notFound(ProblemType.FILE_NOT_FOUND, "You have no file with this id."));
    }

    private void checkLimit(long userId) {
        if (files.countByUserId(userId) >= properties.maxPerUser()) {
            throw ApiException.conflict(
                    ProblemType.FILE_LIMIT_REACHED,
                    "You have " + properties.maxPerUser() + " files; delete one before uploading another.");
        }
    }

    private static String contentType(MultipartFile upload) {
        try (InputStream in = upload.getInputStream()) {
            return FileType.of(in.readNBytes(FileType.SIGNATURE_LENGTH))
                    .map(FileType::contentType)
                    .orElseThrow(() -> new ApiException(
                            HttpStatus.UNSUPPORTED_MEDIA_TYPE,
                            ProblemType.FILE_TYPE_NOT_ALLOWED,
                            "Only PNG, JPEG, GIF, WebP and PDF files are accepted."));
        } catch (IOException ex) {
            throw new UncheckedIOException(ex);
        }
    }

    /**
     * Makes a client's file name safe to store and show.
     *
     * @param name the name sent by the client, possibly with a path, or {@code null}
     * @return its last path segment without control and invisible formatting characters, at most 255 characters;
     *         {@code file} if nothing is left
     */
    static String cleanName(String name) {
        if (name == null) {
            return "file";
        }
        String last = name.substring(Math.max(name.lastIndexOf('/'), name.lastIndexOf('\\')) + 1);
        // Cut first: \p{C} also removes the half of a surrogate pair the cut may leave.
        String clean = last.substring(0, Math.min(last.length(), MAX_NAME_LENGTH))
                .replaceAll("\\p{C}", "")
                .strip();
        return clean.isEmpty() ? "file" : clean;
    }

    /**
     * An opened file.
     *
     * @param file     the file
     * @param contents its contents, to be closed by the receiver
     */
    public record Download(FileResponse file, InputStream contents) {}
}
