package in.anytimework.atwbackend.attendance;

import org.springframework.jdbc.core.JdbcTemplate;

import java.time.Duration;
import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.UUID;

import static org.awaitility.Awaitility.await;

/**
 * Test support for the attendance listeners that write payroll in the background (plan §18 AP-4, AJ-21): a day becomes
 * final, its transaction publishes an {@code AttendanceDayFinalizedEvent}, and after the commit the day-credit listener
 * credits it; an assignment ends, its transaction publishes a {@code VacancyAssignmentEndedEvent}, and after the commit
 * the exit listener releases its Salary pay (payroll redesign step 1i). An integration test that makes days final or
 * ends assignments waits for ITS OWN publications before it asserts credits or deletes its rows, so no listener works
 * on rows being deleted. It never waits for an empty outbox: other test classes share the database.
 *
 * <p>A publication is attempted once Spring Modulith marked it {@code COMPLETED} or {@code FAILED}; {@code PUBLISHED},
 * {@code PROCESSING} and {@code RESUBMITTED} are still on their way. A {@code FAILED} one also has no completion date,
 * so a wait on {@code completion_date} would never end for it.</p>
 */
public final class CreditPublications {

    /** {@code AttendanceDayFinalizedListener.ID}, stored as each day-credit publication's {@code listener_id}. */
    public static final String LISTENER_ID = "attendance.credit-final-day";

    /** {@code ReleasePayAtExitListener.ID}, stored as each exit-release publication's {@code listener_id} (step 1i). */
    public static final String EXIT_RELEASE_LISTENER_ID = "attendance.release-pay-at-exit";

    private static final Duration TIMEOUT = Duration.ofSeconds(30);

    private static final String ON_THEIR_WAY = "status IN ('PUBLISHED', 'PROCESSING', 'RESUBMITTED')";

    private CreditPublications() {
    }

    /**
     * Waits (up to 30 seconds) until every credit publication about these assignments has been attempted.
     *
     * @param vacancyApplicationIds the test's own assignments; nothing to wait for when empty
     */
    public static void awaitAttempted(JdbcTemplate jdbc, Collection<UUID> vacancyApplicationIds) {
        awaitAttempted(jdbc, LISTENER_ID, vacancyApplicationIds);
    }

    /** {@link #awaitAttempted(JdbcTemplate, Collection)} for one assignment. */
    public static void awaitAttempted(JdbcTemplate jdbc, UUID vacancyApplicationId) {
        awaitAttempted(jdbc, List.of(vacancyApplicationId));
    }

    /** How many credit publications about these assignments failed (they stay for "retry now" or a restart). */
    public static int failed(JdbcTemplate jdbc, Collection<UUID> vacancyApplicationIds) {
        return vacancyApplicationIds.isEmpty() ? 0
                : count(jdbc, LISTENER_ID, vacancyApplicationIds, "status = 'FAILED'");
    }

    /** How many credit publications about these assignments exist, in any status. */
    public static int published(JdbcTemplate jdbc, Collection<UUID> vacancyApplicationIds) {
        return vacancyApplicationIds.isEmpty() ? 0 : count(jdbc, LISTENER_ID, vacancyApplicationIds, "TRUE");
    }

    /**
     * Waits (up to 30 seconds) until every exit-release publication about these assignments has been attempted: an
     * assignment ended through the real services publishes one for every vacancy type (the listener itself skips the
     * types that aren't Salary).
     *
     * @param vacancyApplicationIds the test's own assignments; nothing to wait for when empty
     */
    public static void awaitExitReleasesAttempted(JdbcTemplate jdbc, Collection<UUID> vacancyApplicationIds) {
        awaitAttempted(jdbc, EXIT_RELEASE_LISTENER_ID, vacancyApplicationIds);
    }

    /** {@link #awaitExitReleasesAttempted(JdbcTemplate, Collection)} for one assignment. */
    public static void awaitExitReleasesAttempted(JdbcTemplate jdbc, UUID vacancyApplicationId) {
        awaitExitReleasesAttempted(jdbc, List.of(vacancyApplicationId));
    }

    /** How many exit-release publications about these assignments failed (the outbox job would resend them). */
    public static int exitReleasesFailed(JdbcTemplate jdbc, Collection<UUID> vacancyApplicationIds) {
        return vacancyApplicationIds.isEmpty() ? 0
                : count(jdbc, EXIT_RELEASE_LISTENER_ID, vacancyApplicationIds, "status = 'FAILED'");
    }

    /** How many exit-release publications about these assignments exist, in any status. */
    public static int exitReleasesPublished(JdbcTemplate jdbc, Collection<UUID> vacancyApplicationIds) {
        return vacancyApplicationIds.isEmpty() ? 0
                : count(jdbc, EXIT_RELEASE_LISTENER_ID, vacancyApplicationIds, "TRUE");
    }

    private static void awaitAttempted(JdbcTemplate jdbc, String listenerId, Collection<UUID> vacancyApplicationIds) {
        if (vacancyApplicationIds.isEmpty()) {
            return;
        }
        await().atMost(TIMEOUT).pollInterval(Duration.ofMillis(100))
                .until(() -> count(jdbc, listenerId, vacancyApplicationIds, ON_THEIR_WAY) == 0);
    }

    private static int count(JdbcTemplate jdbc, String listenerId, Collection<UUID> vacancyApplicationIds,
                             String statusCondition) {
        // The payload holds the assignment id as text: one LIKE per id (the hash index can't serve LIKE; the test
        // database's outbox is small).
        StringBuilder sql = new StringBuilder("SELECT count(*) FROM event_publication WHERE listener_id = ? AND ")
                .append(statusCondition).append(" AND (");
        List<Object> args = new ArrayList<>();
        args.add(listenerId);
        int i = 0;
        for (UUID id : vacancyApplicationIds) {
            sql.append(i++ == 0 ? "" : " OR ").append("serialized_event LIKE ?");
            args.add("%" + id + "%");
        }
        sql.append(')');
        Integer count = jdbc.queryForObject(sql.toString(), Integer.class, args.toArray());
        return count == null ? 0 : count;
    }
}
