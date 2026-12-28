package in.anytimework.atwbackend.shared.scheduling;

import in.anytimework.atwbackend.shared.config.CorrelationIdFilter;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.slf4j.MDC;
import org.springframework.dao.DataAccessException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionSynchronizationManager;

import java.net.InetAddress;
import java.time.Duration;
import java.util.Objects;
import java.util.UUID;
import java.util.function.Supplier;

/**
 * Runs a background job on one app copy at a time, and at most once per period (payroll redesign step 1h-4, plan §18
 * AL-5): the lease method ShedLock uses, on our own {@code scheduled_job} table (V81), with no new library. Azure runs
 * one to ten copies of the app, and every copy's timer fires; this is what lets only one of them do the work.
 *
 * <p><b>How one run goes.</b></p>
 * <ol>
 *   <li><b>Claim</b> (one statement, committed at once): the job's row is created, or taken over when its lease has
 *       run out ({@code locked_until} has passed) and its last finished period isn't this one. A fresh token marks
 *       this run as the holder. No row changed means another copy holds the lease or already did this period: the run
 *       is {@link Outcome#SKIPPED}.</li>
 *   <li><b>Work:</b> the task runs on the calling thread, with its own transactions (none is open around it).</li>
 *   <li><b>Release</b> (one statement): the lease ends now, the outcome and the task's summary (or its error) are
 *       saved, and on success the period is recorded as done. The release matches the token, so a run whose lease ran
 *       out and was taken over by another copy changes nothing (logged as "lease lost").</li>
 * </ol>
 *
 * <p>Times come from the database ({@code now()}), so copies whose clocks differ still agree. A copy killed mid-run
 * holds the lease until it runs out ({@code lockAtMostFor}), so pick that as the job's longest expected run. A run
 * that takes longer can overlap the next copy's run: every job here is safe to repeat (each item has its own lock and
 * check), so that costs time, never money.</p>
 *
 * <p>The log lines of one run share a {@code traceId} (the run's token), so a run can be followed in Log Analytics like
 * one HTTP request.</p>
 */
@Component
public class ScheduledJobRunner {

    /** How a call went. */
    public enum Outcome {
        /** Another copy holds the lease, or this period is already done: nothing ran. */
        SKIPPED,
        /** The task finished; the period is recorded as done. */
        SUCCEEDED,
        /** The task threw; the error is saved and the period stays open, so the next timer tries it again. */
        FAILED
    }

    private static final Logger log = LoggerFactory.getLogger(ScheduledJobRunner.class);

    /** The size of {@code last_summary} and {@code last_error}. */
    static final int MAX_TEXT = 2000;

    /** The size of {@code job_name}. */
    static final int MAX_JOB_NAME = 100;

    /** The size of {@code last_completed_period}. */
    static final int MAX_PERIOD = 20;

    private static final String CLAIM = """
            INSERT INTO scheduled_job AS j (job_name, lock_token, locked_by, locked_at, locked_until, last_started_at,
                                            last_outcome)
            VALUES (?, ?, ?, now(), now() + CAST(? AS interval), now(), 'RUNNING')
            ON CONFLICT (job_name) DO UPDATE
               SET lock_token = EXCLUDED.lock_token, locked_by = EXCLUDED.locked_by, locked_at = EXCLUDED.locked_at,
                   locked_until = EXCLUDED.locked_until, last_started_at = EXCLUDED.last_started_at,
                   last_finished_at = NULL, last_outcome = 'RUNNING', last_summary = NULL, last_error = NULL
             WHERE j.locked_until <= now()
               AND j.last_completed_period IS DISTINCT FROM ?
            """;

    private static final String RELEASE = """
            UPDATE scheduled_job
               SET locked_until = GREATEST(now(), locked_at), last_finished_at = now(), last_outcome = ?,
                   last_summary = ?, last_error = ?,
                   last_completed_period = CASE WHEN ? THEN ? ELSE last_completed_period END
             WHERE job_name = ? AND lock_token = ?
            """;

    private final JdbcTemplate jdbc;
    private final String holder;

    public ScheduledJobRunner(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
        this.holder = holderName();
    }

    /**
     * Runs {@code task} unless another copy holds {@code jobName}'s lease or {@code period} is already done.
     *
     * @param jobName       the job, for example {@code attendance.nightly} (at most {@value #MAX_JOB_NAME} characters)
     * @param period        what one run covers, for example the date {@code 2026-12-25} (at most {@value #MAX_PERIOD}
     *                      characters): a later call for the same period is skipped once a run of it succeeded
     * @param lockAtMostFor how long the lease lasts when the run never gives it back (the copy was killed)
     * @param task          the work; returns the one-line summary saved on the job's row. A throw fails the run
     * @return what happened; a failure is logged and saved, never thrown. When the database can't be reached for the
     *         claim (it is stopped, say), the run doesn't start, a warning is logged and {@code FAILED} returned
     * @throws IllegalStateException when called inside a transaction (the claim must commit before the work starts)
     */
    public Outcome runOnce(String jobName, String period, Duration lockAtMostFor, Supplier<String> task) {
        Objects.requireNonNull(jobName, "jobName");
        Objects.requireNonNull(period, "period");
        Objects.requireNonNull(lockAtMostFor, "lockAtMostFor");
        Objects.requireNonNull(task, "task");
        if (jobName.isBlank() || jobName.length() > MAX_JOB_NAME) {
            throw new IllegalArgumentException("jobName must be 1 to " + MAX_JOB_NAME + " characters: " + jobName);
        }
        if (period.isBlank() || period.length() > MAX_PERIOD) {
            throw new IllegalArgumentException("period must be 1 to " + MAX_PERIOD + " characters: " + period);
        }
        if (!lockAtMostFor.isPositive()) {
            throw new IllegalArgumentException("lockAtMostFor must be positive, not " + lockAtMostFor);
        }
        if (TransactionSynchronizationManager.isActualTransactionActive()) {
            throw new IllegalStateException("A scheduled job runs outside any transaction: " + jobName);
        }
        UUID token = UUID.randomUUID();
        int claimed;
        try {
            claimed = jdbc.update(CLAIM, jobName, token, holder, lockAtMostFor.toSeconds() + " seconds", period);
        } catch (DataAccessException e) {
            // One warning per tick, not a scheduler stack trace: the next tick tries again.
            log.warn("Job {} not started for {}: its row can't be claimed ({})", jobName, period, e.getMessage());
            return Outcome.FAILED;
        }
        if (claimed == 0) {
            log.debug("Job {} skipped for {}: another copy holds it, or this period is done", jobName, period);
            return Outcome.SKIPPED;
        }
        String previousTraceId = MDC.get(CorrelationIdFilter.MDC_KEY);
        MDC.put(CorrelationIdFilter.MDC_KEY, token.toString());
        try {
            log.info("Job {} started for {} on {}", jobName, period, holder);
            String summary;
            try {
                summary = task.get();
            } catch (RuntimeException e) {
                log.error("Job {} failed for {}", jobName, period, e);
                release(jobName, token, period, Outcome.FAILED, null, errorText(e));
                return Outcome.FAILED;
            }
            log.info("Job {} finished for {}: {}", jobName, period, summary);
            release(jobName, token, period, Outcome.SUCCEEDED, summary, null);
            return Outcome.SUCCEEDED;
        } finally {
            if (previousTraceId == null) {
                MDC.remove(CorrelationIdFilter.MDC_KEY);
            } else {
                MDC.put(CorrelationIdFilter.MDC_KEY, previousTraceId);
            }
        }
    }

    private void release(String jobName, UUID token, String period, Outcome outcome, String summary, String error) {
        boolean succeeded = outcome == Outcome.SUCCEEDED;
        int released;
        try {
            released = jdbc.update(RELEASE, outcome.name(), truncate(summary), truncate(error), succeeded, period,
                    jobName, token);
        } catch (DataAccessException e) {
            log.warn("Job {} finished for {} ({}), but its row can't be updated ({}): the lease runs out on its own and "
                    + "the period isn't marked done, so a later tick runs it again", jobName, period, outcome,
                    e.getMessage());
            return;
        }
        if (released == 0) {
            log.warn("Job {} lost its lease for {} before it finished: another copy took the job over, so this run's "
                    + "outcome ({}) isn't saved. Raise the job's lease if its runs take this long.", jobName, period,
                    outcome);
        }
    }

    private static String errorText(RuntimeException e) {
        String message = e.getMessage();
        return e.getClass().getSimpleName() + (message == null || message.isBlank() ? "" : ": " + message);
    }

    private static String truncate(String text) {
        return text == null || text.length() <= MAX_TEXT ? text : text.substring(0, MAX_TEXT - 1) + "…";
    }

    /** This copy's name in {@code locked_by}: the container's host name (the replica's name on Azure). */
    private static String holderName() {
        String name = System.getenv("HOSTNAME");
        if (name == null || name.isBlank()) {
            try {
                name = InetAddress.getLocalHost().getHostName();
            } catch (Exception e) {
                name = "unknown";
            }
        }
        return name.length() <= 255 ? name : name.substring(0, 255);
    }
}
