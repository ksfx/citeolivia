package com.citeolivia.library;

import java.time.Instant;
import java.util.Locale;

/**
 * Metadata of an attached file (without contents).
 *
 * @param shared visible to all project members (otherwise only to the uploader)
 * @param uploadedBy display name of the uploader
 * @param mine uploaded by the current user (only they can change the visibility)
 */
public record AttachmentInfo(
        Long id,
        Long referenceEntryId,
        String fileName,
        long sizeBytes,
        Instant createdAt,
        boolean shared,
        String uploadedBy,
        boolean mine) {

    /** "1,2 MB" */
    public String sizeLabel() {
        if (sizeBytes < 1024) {
            return sizeBytes + " B";
        }
        if (sizeBytes < 1024 * 1024) {
            return String.format(Locale.GERMAN, "%.0f KB", sizeBytes / 1024.0);
        }
        return String.format(Locale.GERMAN, "%.1f MB", sizeBytes / (1024.0 * 1024.0));
    }
}
