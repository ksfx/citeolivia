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
        Instant withdrawnAt,
        Instant trialEndsAt,
        boolean billingExempt,
        Instant paidUntil) {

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

    /** Short billing state for the admin list (only shown while billing is switched on). */
    public String billingLabel() {
        DateTimeFormatter day = DateTimeFormatter.ofPattern("dd.MM.yyyy");
        if (billingExempt) {
            return "kostenlos";
        }
        if (paidUntil != null && paidUntil.isAfter(Instant.now())) {
            return "bezahlt bis " + day.format(paidUntil.atZone(ZoneId.systemDefault()));
        }
        if (trialEndsAt == null) {
            return "Test noch nicht gestartet";
        }
        return (trialEndsAt.isAfter(Instant.now()) ? "Test bis " : "Test beendet am ")
                + day.format(trialEndsAt.atZone(ZoneId.systemDefault()));
    }
}
