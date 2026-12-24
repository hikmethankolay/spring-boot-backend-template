package com.hikmethankolay.template.file;

import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.Optional;

/**
 * The file types users may upload, recognized by their first bytes: the name and {@code Content-Type} the client sends
 * prove nothing. Add a constant to accept another type.
 */
enum FileType {
    /** PNG image. */
    PNG("image/png", "\u0089PNG\r\n\u001a\n"),
    /** JPEG image. */
    JPEG("image/jpeg", "\u00ff\u00d8\u00ff"),
    /** GIF image. */
    GIF("image/gif", "GIF8"),
    /** PDF document. */
    PDF("application/pdf", "%PDF-");

    /** Length of the longest signature. */
    static final int SIGNATURE_LENGTH = 8;

    private final String contentType;

    private final String signature;

    /**
     * Creates a type.
     *
     * @param contentType its media type
     * @param signature   the first bytes of every such file, one per character
     */
    FileType(String contentType, String signature) {
        this.contentType = contentType;
        this.signature = signature;
    }

    /**
     * Returns the media type.
     *
     * @return e.g. {@code image/png}
     */
    String contentType() {
        return contentType;
    }

    /**
     * Recognizes a file.
     *
     * @param start its first {@link #SIGNATURE_LENGTH} bytes, or all of a shorter file
     * @return the type, or empty if it is not an accepted one
     */
    static Optional<FileType> of(byte[] start) {
        String text = new String(start, StandardCharsets.ISO_8859_1);
        return Arrays.stream(values())
                .filter(type -> text.startsWith(type.signature))
                .findFirst();
    }
}
