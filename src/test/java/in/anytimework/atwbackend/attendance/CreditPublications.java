package in.anytimework.atwbackend.attendance;

import org.springframework.jdbc.core.JdbcTemplate;

import java.time.Duration;
import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.UUID;

import static org.awaitility.Awaitility.await;

/**
 * Test support for the day-credit events (plan §18 AP-4): a day becomes final, its transaction publishes an
 * {@code AttendanceDayFinalizedEvent}, and after the commit the listener credits it in the background. An integration
 * test that makes days final waits for ITS OWN events before it asserts credits or deletes its rows, so the listener
 * never works on rows being deleted. It never waits for an empty outbox: other test classes share the database.
 *
 * <p>A publication is attempted once Spring Modulith marked it {@code COMPLETED} or {@code FAILED}; {@code PUBLISHED},
 * {@code PROCESSING} and {@code RESUBMITTED} are still on their way. A {@code FAILED} one also has no completion date,
 * so a wait on {@code completion_date} would never end for it.</p>
 */
public final class CreditPublications {

    /** {@code AttendanceDayFinalizedListener.ID}, stored as each publication's {@code listener_id}. */
    public static final String LISTENER_ID = "attendance.credit-final-day";

    private static final Duration TIMEOUT = Duration.ofSeconds(30);

    private CreditPublications() {
    }

    /**
     * Waits (up to 30 seconds) until every credit publication about these assignments has been attempted.
     *
     * @param vacancyApplicationIds the test's own assignments; nothing to wait for when empty
     */
    public static void awaitAttempted(JdbcTemplate jdbc, Collection<UUID> vacancyApplicationIds) {
        if (vacancyApplicationIds.isEmpty()) {
            return;
        }
        await().atMost(TIMEOUT).pollInterval(Duration.ofMillis(100))
                .until(() -> count(jdbc, vacancyApplicationIds, "status IN ('PUBLISHED', 'PROCESSING', 'RESUBMITTED')")
                        == 0);
    }

    /** {@link #awaitAttempted(JdbcTemplate, Collection)} for one assignment. */
    public static void awaitAttempted(JdbcTemplate jdbc, UUID vacancyApplicationId) {
        awaitAttempted(jdbc, List.of(vacancyApplicationId));
    }

    /** How many credit publications about these assignments failed (they stay for "retry now" or a restart). */
    public static int failed(JdbcTemplate jdbc, Collection<UUID> vacancyApplicationIds) {
        return vacancyApplicationIds.isEmpty() ? 0 : count(jdbc, vacancyApplicationIds, "status = 'FAILED'");
    }

    /** How many credit publications about these assignments exist, in any status. */
    public static int published(JdbcTemplate jdbc, Collection<UUID> vacancyApplicationIds) {
        return vacancyApplicationIds.isEmpty() ? 0 : count(jdbc, vacancyApplicationIds, "TRUE");
    }

    private static int count(JdbcTemplate jdbc, Collection<UUID> vacancyApplicationIds, String statusCondition) {
        // The payload holds the assignment id as text: one LIKE per id (the hash index can't serve LIKE; the test
        // database's outbox is small).
        StringBuilder sql = new StringBuilder("SELECT count(*) FROM event_publication WHERE listener_id = ? AND ")
                .append(statusCondition).append(" AND (");
        List<Object> args = new ArrayList<>();
        args.add(LISTENER_ID);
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
