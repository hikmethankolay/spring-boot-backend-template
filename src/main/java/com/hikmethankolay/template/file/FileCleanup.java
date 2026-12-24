package com.hikmethankolay.template.file;

import java.util.List;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import software.amazon.awssdk.core.exception.SdkException;

/**
 * Removes stored objects whose file, or whose owner, was deleted, and those of uploads that never finished. They wait
 * in {@code file_deletions} until the storage confirms, so an outage delays the removal but loses nothing. While files
 * are disabled the queue only grows; it is worked off once they are enabled again.
 */
@Component
public class FileCleanup {

    private static final Logger log = LoggerFactory.getLogger(FileCleanup.class);

    private final JdbcTemplate jdbc;

    private final ObjectProvider<FileStorage> storage;

    /**
     * Creates the job.
     *
     * @param jdbc    reads the queue
     * @param storage the contents; none while files are disabled
     */
    FileCleanup(JdbcTemplate jdbc, ObjectProvider<FileStorage> storage) {
        this.jdbc = jdbc;
        this.storage = storage;
    }

    /**
     * Removes the objects that are due, once a minute on every instance. Runs may overlap: removing an object twice
     * is harmless.
     */
    @Scheduled(cron = "20 * * * * *")
    public void removeDue() {
        storage.ifAvailable(this::removeDue);
    }

    private void removeDue(FileStorage contents) {
        // shortcut: 1000 objects a minute, one request each; use DeleteObjects batches if the queue ever falls behind.
        List<UUID> due = jdbc.queryForList("""
                select object_key from file_deletions where delete_after <= now()
                order by delete_after limit 1000""", UUID.class);
        for (UUID key : due) {
            try {
                contents.delete(key);
            } catch (SdkException ex) {
                // To the back of the queue, so one object that cannot be removed does not hold up the others.
                jdbc.update(
                        "update file_deletions set delete_after = now() + interval '10 minutes' where object_key = ?",
                        key);
                log.warn("Could not remove stored object {}; retrying in 10 minutes", key, ex);
                return;
            }
            jdbc.update("delete from file_deletions where object_key = ?", key);
        }
    }
}
