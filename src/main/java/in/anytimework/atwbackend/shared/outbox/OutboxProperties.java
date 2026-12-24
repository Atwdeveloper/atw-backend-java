package in.anytimework.atwbackend.shared.outbox;

import org.springframework.boot.context.properties.ConfigurationProperties;

import java.time.Duration;
import java.util.Objects;

/**
 * How the outbox job looks after {@code event_publication} ({@link OutboxMaintenance}), bound from
 * {@code atw.outbox.*}. Each can be overridden by its environment variable ({@code ATW_OUTBOX_STUCK_AFTER},
 * {@code ATW_OUTBOX_MAX_ATTEMPTS}, {@code ATW_OUTBOX_RETENTION}, {@code ATW_OUTBOX_BATCH_SIZE}; application.properties).
 *
 * @param stuckAfter  an event still not finished this long after it was sent (or last retried) is treated as failed:
 *                    the app copy handling it stopped (a deploy, a crash), so it is retried. At least 15 minutes: a
 *                    listener that is only slow gets a second, overlapping delivery, so a short limit would send
 *                    many
 * @param maxAttempts tries per event, the first delivery included; an event that fails them all is moved to
 *                    {@code event_publication_dead_letter} (8 tries span about 16 hours)
 * @param retention   how long a finished event is kept before it is deleted
 * @param batchSize   the most failed events one run retries, fewer while earlier retries are still running
 */
@ConfigurationProperties(prefix = "atw.outbox")
public record OutboxProperties(Duration stuckAfter, int maxAttempts, Duration retention, int batchSize) {

    /** The shortest stuck limit allowed. */
    static final Duration MIN_STUCK_AFTER = Duration.ofMinutes(15);

    public OutboxProperties {
        Objects.requireNonNull(stuckAfter, "atw.outbox.stuck-after");
        Objects.requireNonNull(retention, "atw.outbox.retention");
        if (stuckAfter.compareTo(MIN_STUCK_AFTER) < 0) {
            throw new IllegalArgumentException("atw.outbox.stuck-after must be at least " + MIN_STUCK_AFTER + ", not "
                    + stuckAfter);
        }
        if (!retention.isPositive()) {
            throw new IllegalArgumentException("atw.outbox.retention must be positive, not " + retention);
        }
        if (maxAttempts < 2) {
            throw new IllegalArgumentException("atw.outbox.max-attempts must be at least 2, not " + maxAttempts);
        }
        if (batchSize < 1 || batchSize > 1000) {
            throw new IllegalArgumentException("atw.outbox.batch-size must be 1 to 1000, not " + batchSize);
        }
    }
}
