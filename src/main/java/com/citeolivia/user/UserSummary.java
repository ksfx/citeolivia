package com.citeolivia.user;

import java.time.Instant;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;

/**
 * Read model for user lists – never exposes the password hash.
 *
 * @param withdrawnAt time of the latest electronic withdrawal, or null
 */
public record UserSummary(
        Long id,
        String email,
        String displayName,
        boolean enabled,
        Instant createdAt,
        String roles,
        Instant withdrawnAt) {

    private static final DateTimeFormatter FORMAT = DateTimeFormatter.ofPattern("dd.MM.yyyy HH:mm");

    public String createdAtFormatted() {
        return createdAt == null ? "" : FORMAT.format(createdAt.atZone(ZoneId.systemDefault()));
    }

    public String withdrawnAtFormatted() {
        return withdrawnAt == null ? null : FORMAT.format(withdrawnAt.atZone(ZoneId.systemDefault()));
    }

    /** Day of the automatic deletion after a withdrawal (only while the account stays locked). */
    public String deletionDueFormatted(int deletionDays) {
        return withdrawnAt == null
                ? null
                : DateTimeFormatter.ofPattern("dd.MM.yyyy")
                        .format(withdrawnAt
                                .plus(java.time.Duration.ofDays(deletionDays))
                                .atZone(ZoneId.systemDefault()));
    }
}
