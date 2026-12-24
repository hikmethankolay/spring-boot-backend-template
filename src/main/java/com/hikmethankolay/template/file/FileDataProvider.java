package com.hikmethankolay.template.file;

import com.hikmethankolay.template.user.PersonalDataProvider;
import org.springframework.stereotype.Component;

/** Adds the user's files to the personal data export. */
@Component
public class FileDataProvider implements PersonalDataProvider {

    private final FileService fileService;

    /**
     * Creates the provider.
     *
     * @param fileService lists the files
     */
    public FileDataProvider(FileService fileService) {
        this.fileService = fileService;
    }

    /**
     * Returns the section name.
     *
     * @return {@code files}
     */
    @Override
    public String section() {
        return "files";
    }

    /**
     * Lists the user's files.
     *
     * @param userId the user
     * @return every file without its contents, oldest first
     */
    @Override
    public Object export(long userId) {
        return fileService.export(userId);
    }
}
