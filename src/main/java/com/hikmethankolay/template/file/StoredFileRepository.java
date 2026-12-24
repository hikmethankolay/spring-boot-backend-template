package com.hikmethankolay.template.file;

import java.util.List;
import java.util.Optional;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;

/** Data access for {@link StoredFile}. Every query is scoped to an owner, so one user never sees another's files. */
public interface StoredFileRepository extends JpaRepository<StoredFile, Long> {

    /**
     * Finds a file of one user.
     *
     * @param id     file id
     * @param userId owner id
     * @return the file, or empty if it does not exist or belongs to someone else
     */
    Optional<StoredFile> findByIdAndUserId(long id, long userId);

    /**
     * Lists the files of one user.
     *
     * @param userId   owner id
     * @param pageable page, size and sort order
     * @return one page of files
     */
    Page<StoredFile> findAllByUserId(long userId, Pageable pageable);

    /**
     * Counts the files of one user.
     *
     * @param userId owner id
     * @return how many files the user has
     */
    long countByUserId(long userId);

    /**
     * Holds a lock on a user's files until the transaction ends, so concurrent uploads count one after another.
     *
     * @param userId owner id
     * @return always 1
     */
    @Query(value = "select 1 from pg_advisory_xact_lock(hashtextextended('files:' || :userId, 0))", nativeQuery = true)
    int lockUser(long userId);

    /**
     * Lists every file of one user, for the personal data export.
     *
     * @param userId owner id
     * @return the files, oldest first
     */
    List<StoredFile> findAllByUserIdOrderByIdAsc(long userId);
}
