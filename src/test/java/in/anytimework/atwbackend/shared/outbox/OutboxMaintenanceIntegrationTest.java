package in.anytimework.atwbackend.shared.outbox;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.SqlParameterValue;
import org.springframework.modulith.events.FailedEventPublications;
import org.springframework.test.context.ActiveProfiles;

import java.sql.Types;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * {@link OutboxMaintenance}'s steps against the real {@code atw_test} database (Spring Modulith's
 * {@code event_publication} and V81's {@code event_publication_dead_letter}; payroll redesign step 1h-4). The rows are
 * synthetic, under this test's own listener ids, and dated December 1999, and each step is called with a "now" of
 * 1 January 2000: the date-bound steps (rescue, giving up, retry, purge) can then reach no real row, and the retry step
 * sends only this test's events (Spring Modulith finds no listener for them and marks them failed again). The
 * dead-letter step is bound by the try count instead: no real row in the test database has 8 tries (only a retry adds
 * one, and no job runs in tests).
 */
@SpringBootTest
@ActiveProfiles("test")
class OutboxMaintenanceIntegrationTest {

    private static final String LISTENER_PREFIX = "test.outbox-it.";
    /** The "now" of every step here; the settings are the defaults: 1 hour, 8 tries, 7 days. */
    private static final Instant NOW = Instant.parse("2000-01-01T00:00:00Z");
    /** An event class no version of the app has. */
    private static final String MISSING_CLASS = "in.anytimework.atwbackend.NoSuchEvent";

    @Autowired
    private OutboxMaintenance maintenance;
    @Autowired
    private FailedEventPublications failedPublications;
    @Autowired
    private JdbcTemplate jdbc;

    private String listener;

    @BeforeEach
    void newListener() {
        deleteSyntheticRows();
        listener = LISTENER_PREFIX + UUID.randomUUID();
    }

    @AfterEach
    void deleteTheTestsRows() {
        deleteSyntheticRows();
    }

    // ========================================================================================================= rescue

    /**
     * An event still unfinished an hour after it was sent, or last retried, is marked FAILED (its app copy stopped), so
     * the retry step picks it up. Finished and failed events, and one sent or retried within the hour, are untouched.
     */
    @Test
    void rescue_marksFailed_whatIsUnfinishedAnHourAfterItWasSentOrRetried() {
        UUID published = insert("PUBLISHED", "1999-12-31T22:00:00Z", null, null, 1);
        UUID processing = insert("PROCESSING", "1999-12-31T22:59:59Z", null, null, 1);
        UUID resubmittedOld = insert("RESUBMITTED", "1999-12-30T00:00:00Z", null, "1999-12-31T22:30:00Z", 2);
        UUID resubmittedRecently = insert("RESUBMITTED", "1999-12-30T00:00:00Z", null, "1999-12-31T23:30:00Z", 2);
        UUID sentRecently = insert("PUBLISHED", "1999-12-31T23:00:00Z", null, null, 1);
        UUID completed = insert("COMPLETED", "1999-12-31T21:00:00Z", "1999-12-31T21:00:01Z", null, 1);
        UUID failed = insert("FAILED", "1999-12-31T00:00:00Z", null, null, 1);

        assertThat(maintenance.rescueStuck(NOW)).isEqualTo(3);

        assertThat(status(published)).isEqualTo("FAILED");
        assertThat(status(processing)).isEqualTo("FAILED");
        assertThat(status(resubmittedOld)).isEqualTo("FAILED");
        assertThat(status(resubmittedRecently)).as("retried within the hour").isEqualTo("RESUBMITTED");
        assertThat(status(sentRecently)).as("exactly an hour: not yet").isEqualTo("PUBLISHED");
        assertThat(status(completed)).isEqualTo("COMPLETED");
        assertThat(status(failed)).isEqualTo("FAILED");
    }

    // ==================================================================================================== dead-letter

    /**
     * A FAILED event with 8 tries is moved to the dead-letter table as it was, with the moment it was given up on; one
     * with 7, and an event not failed (whatever its count), stay. An event already in the dead-letter table (moved back
     * by a person, failed again) replaces its old dead-letter row.
     */
    @Test
    void deadLetter_movesAFailedEventWithAllItsTries_andReplacesAnEarlierDeadLetterOfTheSameEvent() {
        UUID eightTries = insert("FAILED", "1999-12-01T10:00:00Z", null, "1999-12-02T06:00:00Z", 8);
        UUID sevenTries = insert("FAILED", "1999-12-01T10:00:00Z", null, "1999-12-02T02:00:00Z", 7);
        UUID stillRunning = insert("RESUBMITTED", "1999-12-01T10:00:00Z", null, "1999-12-31T23:59:00Z", 9);
        UUID failedAgain = insert("FAILED", "1999-12-10T10:00:00Z", null, "1999-12-15T00:00:00Z", 10);
        jdbc.update("INSERT INTO event_publication_dead_letter (id, listener_id, event_type, serialized_event, "
                        + "publication_date, completion_attempts, last_resubmission_date, dead_lettered_at) "
                        + "VALUES (?, ?, 'java.lang.String', '\"old\"', ?, 8, NULL, ?)",
                failedAgain, listener, at("1999-12-10T10:00:00Z"), at("1999-11-01T00:00:00Z"));

        assertThat(maintenance.deadLetter(NOW)).isEqualTo(2);

        assertThat(exists(eightTries)).isFalse();
        assertThat(exists(failedAgain)).isFalse();
        assertThat(status(sevenTries)).isEqualTo("FAILED");
        assertThat(status(stillRunning)).isEqualTo("RESUBMITTED");

        Map<String, Object> moved = deadLetter(eightTries);
        assertThat(moved).containsEntry("listener_id", listener).containsEntry("event_type", "java.lang.String")
                .containsEntry("serialized_event", "\"synthetic\"").containsEntry("completion_attempts", 8);
        assertThat(instant(moved.get("publication_date"))).isEqualTo(Instant.parse("1999-12-01T10:00:00Z"));
        assertThat(instant(moved.get("last_resubmission_date"))).isEqualTo(Instant.parse("1999-12-02T06:00:00Z"));
        assertThat(instant(moved.get("dead_lettered_at"))).isEqualTo(NOW);

        Map<String, Object> replaced = deadLetter(failedAgain);
        assertThat(replaced).containsEntry("completion_attempts", 10);
        assertThat(instant(replaced.get("last_resubmission_date"))).isEqualTo(Instant.parse("1999-12-15T00:00:00Z"));
        assertThat(instant(replaced.get("dead_lettered_at"))).isEqualTo(NOW);
    }

    // ========================================================================================================== purge

    /**
     * A finished event older than 7 days is deleted, whatever its status: one marked FAILED after it finished (an
     * overlapping delivery that failed after the first one completed) goes too. A newer one, and an unfinished one,
     * stay.
     */
    @Test
    void purge_deletesFinishedEventsOlderThanTheRetention() {
        UUID oldCompleted = insert("COMPLETED", "1999-11-30T10:00:00Z", "1999-12-01T00:00:00Z", null, 1);
        UUID oldWithoutStatus = insert(null, "1999-11-30T10:00:00Z", "1999-12-01T00:00:00Z", null, 1);
        UUID oldFinishedThenFailed = insert("FAILED", "1999-11-30T10:00:00Z", "1999-12-01T00:00:00Z", null, 2);
        UUID recentCompleted = insert("COMPLETED", "1999-12-27T10:00:00Z", "1999-12-28T00:00:00Z", null, 1);
        UUID oldFailed = insert("FAILED", "1999-11-30T10:00:00Z", null, null, 1);

        assertThat(maintenance.purgeCompleted(NOW)).isEqualTo(3);

        assertThat(exists(oldCompleted)).isFalse();
        assertThat(exists(oldWithoutStatus)).isFalse();
        assertThat(exists(oldFinishedThenFailed)).isFalse();
        assertThat(exists(recentCompleted)).isTrue();
        assertThat(exists(oldFailed)).isTrue();
    }

    // ================================================================================== give up what can't be read

    /**
     * A failed event of a class this version doesn't have is never returned by Spring Modulith, so it would stay
     * failed for ever: a day after its last try it is given up and dead-lettered. One tried more recently stays (an
     * older app copy still running during a deploy mustn't give up a newer version's events).
     */
    @Test
    void deadLetter_alsoMovesAFailedEventOfAClassThisVersionDoesntHave_aDayAfterItsLastTry() {
        UUID longGone = insert("FAILED", "1999-12-01T10:00:00Z", null, null, 1, MISSING_CLASS, "{}");
        UUID recentlyGone = insert("FAILED", "1999-12-31T12:00:00Z", null, null, 1, MISSING_CLASS, "{}");

        assertThat(maintenance.deadLetter(NOW)).isEqualTo(1);

        assertThat(exists(longGone)).isFalse();
        assertThat(deadLetter(longGone)).containsEntry("event_type", MISSING_CLASS).containsEntry("completion_attempts", 8);
        assertThat(status(recentlyGone)).isEqualTo("FAILED");
        assertThat(attempts(recentlyGone)).isEqualTo(1);
    }

    /**
     * A due failed event whose stored JSON no longer reads as its class is not sent (Spring Modulith's send would throw
     * and end the run) and, a day after its last try, is given up so the next dead-letter step moves it.
     */
    @Test
    void retry_givesUpAnEventThatCantBeRead_andTheDeadLetterStepThenMovesIt() {
        UUID unreadable = insert("FAILED", "1999-12-01T10:00:00Z", null, null, 1, "java.lang.Integer",
                "\"not a number\"");

        assertThat(maintenance.retryDue(NOW)).isZero();

        assertThat(status(unreadable)).isEqualTo("FAILED");
        assertThat(attempts(unreadable)).isEqualTo(8);
        assertThat(maintenance.deadLetter(NOW)).isEqualTo(1);
        assertThat(exists(unreadable)).isFalse();
    }

    // ========================================================================================================== retry

    /**
     * Review of step 1h-4: more failed events still waiting out their delay than one batch, all older than a due one,
     * no longer hide it. With a batch of 2, the three oldest wait (5 tries, last one an hour ago: the next is 4 hours
     * after it) and the newest is due (one try, 12 hours ago): it alone is sent, and Spring Modulith counts the try.
     */
    @Test
    void retry_findsADueEventBehindMoreWaitingOnesThanOneBatch_andSendsOnlyThatOne() {
        assertThat(jdbc.queryForObject("SELECT count(*) FROM event_publication WHERE status = 'RESUBMITTED'",
                Integer.class)).as("no retry is running, so the batch of 2 has room").isZero();
        OutboxMaintenance batchOfTwo = new OutboxMaintenance(jdbc, failedPublications,
                new OutboxProperties(Duration.ofHours(1), 8, Duration.ofDays(7), 2), Clock.fixed(NOW, ZoneOffset.UTC));
        UUID waiting1 = insert("FAILED", "1999-12-01T00:00:00Z", null, "1999-12-31T23:00:00Z", 5);
        UUID waiting2 = insert("FAILED", "1999-12-02T00:00:00Z", null, "1999-12-31T23:00:00Z", 5);
        UUID waiting3 = insert("FAILED", "1999-12-03T00:00:00Z", null, "1999-12-31T23:00:00Z", 5);
        UUID due = insert("FAILED", "1999-12-31T12:00:00Z", null, null, 1);

        assertThat(batchOfTwo.retryDue(NOW)).isEqualTo(1);

        assertThat(attempts(due)).as("sent once more").isEqualTo(2);
        assertThat(status(due)).as("no listener has this test's id, so it failed again").isEqualTo("FAILED");
        assertThat(List.of(waiting1, waiting2, waiting3)).allSatisfy(id -> assertThat(attempts(id)).isEqualTo(5));
    }

    // ======================================================================================================= helpers

    /** A synthetic {@code String} event of this test's listener; {@code null} dates and status stay NULL. */
    private UUID insert(String status, String publishedAt, String completedAt, String lastResubmittedAt,
                        int attempts) {
        return insert(status, publishedAt, completedAt, lastResubmittedAt, attempts, "java.lang.String",
                "\"synthetic\"");
    }

    /** A synthetic event of this test's listener with the given class and stored JSON. */
    private UUID insert(String status, String publishedAt, String completedAt, String lastResubmittedAt,
                        int attempts, String eventType, String serializedEvent) {
        UUID id = UUID.randomUUID();
        jdbc.update("INSERT INTO event_publication (id, listener_id, event_type, serialized_event, publication_date, "
                        + "completion_date, status, completion_attempts, last_resubmission_date) "
                        + "VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?)",
                id, listener, eventType, serializedEvent, at(publishedAt), at(completedAt),
                new SqlParameterValue(Types.VARCHAR, status), attempts, at(lastResubmittedAt));
        return id;
    }

    private int attempts(UUID id) {
        return jdbc.queryForObject("SELECT completion_attempts FROM event_publication WHERE id = ?", Integer.class, id);
    }

    /** A {@code timestamptz} parameter, typed so a {@code null} binds too. */
    private static SqlParameterValue at(String instant) {
        return new SqlParameterValue(Types.TIMESTAMP_WITH_TIMEZONE,
                instant == null ? null : OffsetDateTime.ofInstant(Instant.parse(instant), ZoneOffset.UTC));
    }

    private String status(UUID id) {
        return jdbc.queryForObject("SELECT status FROM event_publication WHERE id = ?", String.class, id);
    }

    private boolean exists(UUID id) {
        return jdbc.queryForObject("SELECT count(*) FROM event_publication WHERE id = ?", Integer.class, id) == 1;
    }

    private Map<String, Object> deadLetter(UUID id) {
        return jdbc.queryForMap("SELECT * FROM event_publication_dead_letter WHERE id = ?", id);
    }

    private static Instant instant(Object timestamp) {
        return ((java.sql.Timestamp) timestamp).toInstant();
    }

    private void deleteSyntheticRows() {
        jdbc.update("DELETE FROM event_publication WHERE listener_id LIKE ?", LISTENER_PREFIX + "%");
        jdbc.update("DELETE FROM event_publication_dead_letter WHERE listener_id LIKE ?", LISTENER_PREFIX + "%");
    }
}
