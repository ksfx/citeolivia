package com.citeolivia.user;

import java.util.Locale;
import java.util.Optional;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

/**
 * Server-side usage events for the pilot metrics (P7): at most one row per user, type and day. No
 * cookies, no third parties, no content – only "who did what kind of thing on which day". Recording
 * never breaks the action it belongs to (own transaction, errors are only logged).
 */
@Component
public class UsageEvents {

    public enum Type {
        REGISTERED,
        REFERENCE_CREATED,
        WORD_CITATION,
        ACTIVE
    }

    private static final Logger log = LoggerFactory.getLogger(UsageEvents.class);

    private final UsageEventWriter writer;

    UsageEvents(UsageEventWriter writer) {
        this.writer = writer;
    }

    /**
     * Records the event after the surrounding transaction has committed (so that e.g. a new user
     * exists), or immediately if there is none. Never throws.
     */
    public void record(Long userId, Type type) {
        if (userId == null) {
            return;
        }
        if (TransactionSynchronizationManager.isSynchronizationActive()) {
            TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
                @Override
                public void afterCommit() {
                    write(userId, type);
                }
            });
        } else {
            write(userId, type);
        }
    }

    private void write(long userId, Type type) {
        try {
            writer.write(userId, type);
        } catch (RuntimeException e) {
            log.warn("Usage event {} not recorded: {}", type, e.getMessage());
        }
    }

    /** "ws25-medien" -> "WS25-MEDIEN"; anything else than letters, digits, - and _ (2–40) is ignored. */
    public static Optional<String> normalizeCourse(String course) {
        if (course == null) {
            return Optional.empty();
        }
        String c = course.strip().toUpperCase(Locale.ROOT);
        return c.matches("[A-Z0-9_-]{2,40}") ? Optional.of(c) : Optional.empty();
    }
}
