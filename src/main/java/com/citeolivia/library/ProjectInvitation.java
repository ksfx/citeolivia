package com.citeolivia.library;

import java.time.Instant;

/** An invitation link (without the token, which is only shown once on creation). */
public record ProjectInvitation(
        Long id, ProjectRole role, String createdByName, Instant createdAt, Instant expiresAt, int uses) {

    private static final java.time.format.DateTimeFormatter FORMAT =
            java.time.format.DateTimeFormatter.ofPattern("dd.MM.yyyy HH:mm");

    public String expiresAtLabel() {
        return FORMAT.format(expiresAt.atZone(java.time.ZoneId.systemDefault()));
    }

    public boolean isExpired() {
        return expiresAt.isBefore(Instant.now());
    }
}
