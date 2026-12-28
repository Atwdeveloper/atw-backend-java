package in.anytimework.atwbackend.shared.outbox;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.modulith.events.EventPublication;
import org.springframework.modulith.events.FailedEventPublications;
import org.springframework.modulith.events.ResubmissionOptions;
import org.springframework.stereotype.Component;
import org.springframework.util.ClassUtils;

import java.sql.Timestamp;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Predicate;
import java.util.stream.Collectors;

/**
 * Looks after the transactional outbox, {@code event_publication} (payroll redesign step 1h-4; plan §8.3, §18 AJ-18):
 * the Spring Modulith table that holds every event a listener runs after the commit (a day credit, an ending's
 * forgotten check-outs, an email, a KYC result). Spring Modulith marks an event FAILED when its listener throws and
 * leaves it there; nothing retried it except a restart. This job runs every 15 minutes ({@code OutboxMaintenanceJob})
 * and does four things, each one statement or one Modulith call:
 *
 * <ol>
 *   <li><b>Rescue stuck events:</b> an event still not finished {@link OutboxProperties#stuckAfter} after it was sent
 *       or last retried is marked FAILED, so step 3 retries it. It is taken to be abandoned (the app copy handling it
 *       stopped: a deploy, a crash), but nothing can tell that apart from a listener that is only slow or still
 *       queued: then the listener gets a second, overlapping delivery, which every listener here accepts (below).</li>
 *   <li><b>Dead-letter:</b> a FAILED event that has had {@link OutboxProperties#maxAttempts} tries is moved to
 *       {@code event_publication_dead_letter} and logged as an ERROR, so it stops being retried. So is a failed event
 *       this version can no longer read (its class is gone, or its stored JSON no longer fits the class) once a day
 *       has passed since its last try ({@link #GIVE_UP_AFTER}): Spring Modulith skips such an event when it reads,
 *       so it would never be retried or reach its last try. A person looks at it there (HANDOVER.md, "Background
 *       jobs").</li>
 *   <li><b>Retry:</b> the FAILED events that are due are sent to their listener again
 *       ({@link FailedEventPublications#resubmit}), at most {@link OutboxProperties#batchSize} per run (fewer while
 *       earlier retries are still running). Due means: 15 minutes after the first try, then 30 minutes, 1, 2 and then
 *       every 4 hours after the last one ({@link #retryDelay}), so a listener that keeps failing (a missing setting, a
 *       mail server down) is tried about 8 times over 16 hours, not every 15 minutes for ever. The due ones are looked
 *       for among the {@link #READ_WINDOW} oldest failed events, so older events still waiting out their delay don't
 *       hold back a newer one that is due.</li>
 *   <li><b>Purge:</b> finished events older than {@link OutboxProperties#retention} are deleted (nothing reads
 *       them; every day credited by an event leaves one), whatever their status: an overlapping delivery that failed
 *       after the first one finished leaves a finished event marked FAILED.</li>
 * </ol>
 *
 * <p>Every listener behind this table is safe to run twice, also at the same time (a day is never credited twice, a
 * flagged day is no longer open, a KYC result only moves a worker forward, an email is at-least-once by design), so a
 * retry or an overlapping delivery never double-pays. Called by the job's timer through {@code ScheduledJobRunner} (one app copy at a time); tests call
 * {@link #run} directly. No transaction: each statement commits on its own.</p>
 */
@Component
public class OutboxMaintenance {

    private static final Logger log = LoggerFactory.getLogger(OutboxMaintenance.class);

    /** The wait before the first retry; it doubles with each try up to {@link #LONGEST_RETRY_DELAY}. */
    static final Duration FIRST_RETRY_DELAY = Duration.ofMinutes(15);

    /** The longest wait between two tries. */
    static final Duration LONGEST_RETRY_DELAY = Duration.ofHours(4);

    /**
     * How many of the oldest failed events (Spring Modulith reads them oldest first) one run looks through for the due
     * ones. Only events still waiting out their delay can fill it, and each of those is retried within 4 hours and
     * dead-lettered after its last try, so a due event waits behind them only if over this many fail within that time.
     */
    static final int READ_WINDOW = 1000;

    /** How long after its last try a failed event this version can't read is given up (dead-lettered). */
    static final Duration GIVE_UP_AFTER = Duration.ofDays(1);

    /** The most dead-lettered ids one log line lists. */
    private static final int MAX_LOGGED_IDS = 20;

    private static final String RESCUE_STUCK = """
            UPDATE event_publication
               SET status = 'FAILED'
             WHERE completion_date IS NULL
               AND status IN ('PUBLISHED', 'PROCESSING', 'RESUBMITTED')
               AND COALESCE(last_resubmission_date, publication_date) < ?
            """;

    private static final String DEAD_LETTER = """
            WITH moved AS (
                DELETE FROM event_publication
                 WHERE status = 'FAILED' AND completion_date IS NULL AND completion_attempts >= ?
                RETURNING id, listener_id, event_type, serialized_event, publication_date, completion_attempts,
                          last_resubmission_date
            )
            INSERT INTO event_publication_dead_letter AS d (id, listener_id, event_type, serialized_event,
                                                            publication_date, completion_attempts,
                                                            last_resubmission_date, dead_lettered_at)
            SELECT id, listener_id, event_type, serialized_event, publication_date, completion_attempts,
                   last_resubmission_date, ?
              FROM moved
            ON CONFLICT (id) DO UPDATE
               SET completion_attempts = EXCLUDED.completion_attempts,
                   last_resubmission_date = EXCLUDED.last_resubmission_date,
                   dead_lettered_at = EXCLUDED.dead_lettered_at
            RETURNING d.id::text || ' ' || d.listener_id
            """;

    /** The event types that have failed events last tried before the given time. */
    private static final String FAILED_EVENT_TYPES = """
            SELECT DISTINCT event_type
              FROM event_publication
             WHERE status = 'FAILED' AND completion_date IS NULL
               AND COALESCE(last_resubmission_date, publication_date) < ?
            """;

    /** Gives up the failed events of one type last tried before the given time: the dead-letter step moves them. */
    private static final String GIVE_UP_TYPE = """
            UPDATE event_publication
               SET completion_attempts = GREATEST(completion_attempts, ?)
             WHERE status = 'FAILED' AND completion_date IS NULL AND event_type = ?
               AND COALESCE(last_resubmission_date, publication_date) < ?
            """;

    /** Gives up one failed event: the dead-letter step moves it. */
    private static final String GIVE_UP_EVENT = """
            UPDATE event_publication
               SET completion_attempts = GREATEST(completion_attempts, ?)
             WHERE status = 'FAILED' AND completion_date IS NULL AND id = ?
            """;

    /** The retries still running (sent again by an earlier run and not finished yet). */
    private static final String COUNT_RESUBMITTED = """
            SELECT count(*) FROM event_publication WHERE status = 'RESUBMITTED'
            """;

    /** Every finished event older than the retention: a set completion date means finished, whatever the status. */
    private static final String PURGE_COMPLETED = """
            DELETE FROM event_publication
             WHERE completion_date < ?
            """;

    private final JdbcTemplate jdbc;
    private final FailedEventPublications failedPublications;
    private final OutboxProperties properties;
    private final Clock clock;

    public OutboxMaintenance(JdbcTemplate jdbc, FailedEventPublications failedPublications,
                             OutboxProperties properties, Clock clock) {
        this.jdbc = jdbc;
        this.failedPublications = failedPublications;
        this.properties = properties;
        this.clock = clock;
    }

    /**
     * One run of the four steps; returns the summary line saved on the job's row. A retry step that throws (Spring
     * Modulith failing to read or send) doesn't stop the purge: the run finishes, then throws with the summary, so the
     * job's row shows the run FAILED.
     */
    public String run() {
        Instant now = clock.instant();
        int rescued = rescueStuck(now);
        int deadLettered = deadLetter(now);
        int retried = 0;
        RuntimeException retryFailure = null;
        try {
            retried = retryDue(now);
        } catch (RuntimeException e) {
            retryFailure = e;
        }
        int purged = purgeCompleted(now);
        String summary = "Outbox: " + rescued + " stuck marked failed, " + deadLettered + " dead-lettered, "
                + (retryFailure == null ? retried + " retried" : "the retry failed") + ", " + purged
                + " finished deleted.";
        if (retryFailure != null) {
            throw new IllegalStateException(summary + " Retry error: " + retryFailure.getMessage(), retryFailure);
        }
        return summary;
    }

    int rescueStuck(Instant now) {
        int rescued = jdbc.update(RESCUE_STUCK, Timestamp.from(now.minus(properties.stuckAfter())));
        if (rescued > 0) {
            log.warn("Outbox: {} event(s) unfinished for over {} marked FAILED, to be retried", rescued,
                    properties.stuckAfter());
        }
        return rescued;
    }

    int deadLetter(Instant now) {
        giveUpUnloadableTypes(now);
        List<String> moved = jdbc.queryForList(DEAD_LETTER, String.class, properties.maxAttempts(),
                Timestamp.from(now));
        if (!moved.isEmpty()) {
            Map<String, Long> perListener = moved.stream()
                    .collect(Collectors.groupingBy(line -> line.substring(line.indexOf(' ') + 1), TreeMap::new,
                            Collectors.counting()));
            log.error("Outbox: {} event(s) failed {} tries and were moved to event_publication_dead_letter "
                            + "(per listener: {}); first ids: {}. Fix the cause, then move them back "
                            + "(HANDOVER.md, \"Background jobs\").", moved.size(), properties.maxAttempts(),
                    perListener, moved.stream().limit(MAX_LOGGED_IDS).map(line -> line.substring(0, line.indexOf(' ')))
                            .toList());
        }
        return moved.size();
    }

    /**
     * Failed events whose class this version doesn't have, last tried over {@link #GIVE_UP_AFTER} ago: Spring Modulith
     * drops them when it reads, so they are given up here and the dead-letter step moves them. The wait keeps an older
     * app copy still running during a deploy from giving up a newer version's events.
     */
    private void giveUpUnloadableTypes(Instant now) {
        Timestamp lastTriedBefore = Timestamp.from(now.minus(GIVE_UP_AFTER));
        List<String> missing = jdbc.queryForList(FAILED_EVENT_TYPES, String.class, lastTriedBefore).stream()
                .filter(type -> !ClassUtils.isPresent(type, OutboxMaintenance.class.getClassLoader()))
                .toList();
        if (!missing.isEmpty()) {
            jdbc.batchUpdate(GIVE_UP_TYPE, missing.stream()
                    .map(type -> new Object[]{properties.maxAttempts(), type, lastTriedBefore}).toList());
            log.warn("Outbox: failed events of {} type(s) this version doesn't have are given up: {}", missing.size(),
                    missing);
        }
    }

    int retryDue(Instant now) {
        Long running = jdbc.queryForObject(COUNT_RESUBMITTED, Long.class);
        int room = properties.batchSize() - (int) Math.min(running == null ? 0 : running, properties.batchSize());
        if (room == 0) {
            log.info("Outbox: no retry this run, {} earlier retries are still running", running);
            return 0;
        }
        AtomicInteger retried = new AtomicInteger();
        List<UUID> unreadable = new ArrayList<>();
        // Spring Modulith tests each event it read in turn, and sends one this filter accepts before testing the next.
        Predicate<EventPublication> due = publication -> {
            if (retried.get() >= room || !isDue(publication, now)) {
                return false;
            }
            if (!readable(publication)) {
                if (lastTry(publication).isBefore(now.minus(GIVE_UP_AFTER))) {
                    unreadable.add(publication.getIdentifier());
                }
                return false;
            }
            retried.incrementAndGet();
            return true;
        };
        failedPublications.resubmit(ResubmissionOptions.defaults()
                .withBatchSize(READ_WINDOW)
                // The room for retries is this method's own; Spring Modulith's limit would shrink what it reads.
                .withMaxInFlight(Integer.MAX_VALUE)
                // Binds only to rows without a status (none in the v2 schema): never one that may still be running.
                .withMinAge(properties.stuckAfter())
                .withFilter(due));
        if (!unreadable.isEmpty()) {
            jdbc.batchUpdate(GIVE_UP_EVENT, unreadable.stream()
                    .map(id -> new Object[]{properties.maxAttempts(), id}).toList());
            log.warn("Outbox: {} failed event(s) this version can't read are given up, to be dead-lettered: {}",
                    unreadable.size(), unreadable.stream().limit(MAX_LOGGED_IDS).toList());
        }
        if (retried.get() > 0) {
            log.info("Outbox: {} failed event(s) sent to their listener again", retried.get());
        }
        return retried.get();
    }

    /** Whether the event's stored JSON still reads as its class (Spring Modulith reads it only when it sends it). */
    private static boolean readable(EventPublication publication) {
        try {
            publication.getEvent();
            return true;
        } catch (RuntimeException e) {
            log.warn("Outbox: failed event {} can't be read, so it isn't retried: {}", publication.getIdentifier(),
                    e.getMessage());
            return false;
        }
    }

    int purgeCompleted(Instant now) {
        return jdbc.update(PURGE_COMPLETED, Timestamp.from(now.minus(properties.retention())));
    }

    /** Whether a failed event's next try is due: {@link #retryDelay} after its last try (the first delivery counts). */
    static boolean isDue(EventPublication publication, Instant now) {
        return !lastTry(publication).plus(retryDelay(publication.getCompletionAttempts())).isAfter(now);
    }

    /** When the event was last tried: its last retry, else its first delivery. */
    private static Instant lastTry(EventPublication publication) {
        return publication.getLastResubmissionDate() != null ? publication.getLastResubmissionDate()
                : publication.getPublicationDate();
    }

    /**
     * The wait after an event's {@code attempts}-th try (Spring Modulith counts the first delivery as 1): 15 minutes,
     * then 30 minutes, 1 hour, 2 hours, and 4 hours from the 5th try on.
     */
    static Duration retryDelay(int attempts) {
        int doublings = Math.min(Math.max(attempts, 1) - 1, 8);
        Duration delay = FIRST_RETRY_DELAY.multipliedBy(1L << doublings);
        return delay.compareTo(LONGEST_RETRY_DELAY) > 0 ? LONGEST_RETRY_DELAY : delay;
    }
}
