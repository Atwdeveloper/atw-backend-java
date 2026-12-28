package in.anytimework.atwbackend.shared.scheduling;

import in.anytimework.atwbackend.shared.config.CorrelationIdFilter;
import in.anytimework.atwbackend.shared.scheduling.ScheduledJobRunner.Outcome;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.slf4j.MDC;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * {@link ScheduledJobRunner} against the real {@code atw_test} database and V81's {@code scheduled_job} table (payroll
 * redesign step 1h-4, plan §18 AL-5): one copy at a time, once per period, a failure keeps the period open, a lease
 * that ran out is taken over, and a run that lost its lease saves nothing. Every test uses its own job names, and
 * deletes its rows afterwards (the runner commits: it refuses to run inside a transaction).
 */
@SpringBootTest
@ActiveProfiles("test")
class ScheduledJobRunnerIntegrationTest {

    private static final Duration LEASE = Duration.ofMinutes(10);

    @Autowired
    private ScheduledJobRunner runner;
    @Autowired
    private JdbcTemplate jdbc;
    @Autowired
    private PlatformTransactionManager transactionManager;

    private final List<String> jobNames = new ArrayList<>();

    @AfterEach
    void deleteTheTestsJobs() {
        for (String name : jobNames) {
            jdbc.update("DELETE FROM scheduled_job WHERE job_name = ?", name);
        }
        jobNames.clear();
    }

    @Test
    void theFirstRunOfAJob_runsTheTask_andSavesItsOutcomeAndPeriod() {
        String job = newJobName();
        AtomicReference<String> traceIdInTheTask = new AtomicReference<>();

        Outcome outcome = runner.runOnce(job, "2026-12-25", LEASE, () -> {
            traceIdInTheTask.set(MDC.get(CorrelationIdFilter.MDC_KEY));
            return "Did 3 things.";
        });

        assertThat(outcome).isEqualTo(Outcome.SUCCEEDED);
        Map<String, Object> row = row(job);
        assertThat(row.get("last_outcome")).isEqualTo("SUCCEEDED");
        assertThat(row.get("last_summary")).isEqualTo("Did 3 things.");
        assertThat(row.get("last_error")).isNull();
        assertThat(row.get("last_completed_period")).isEqualTo("2026-12-25");
        assertThat(row.get("last_finished_at")).isNotNull();
        assertThat(row.get("locked_by")).asString().isNotBlank();
        assertThat(jdbc.queryForObject("SELECT locked_until <= now() FROM scheduled_job WHERE job_name = ?",
                Boolean.class, job)).as("the lease ended with the run").isTrue();
        assertThat(traceIdInTheTask.get()).as("the run's log lines share its token as their traceId")
                .isEqualTo(row.get("lock_token").toString());
        assertThat(MDC.get(CorrelationIdFilter.MDC_KEY)).as("and the caller's MDC is left as it was").isNull();
    }

    @Test
    void aPeriodAlreadyDone_isSkipped_andTheNextPeriodRuns() {
        String job = newJobName();
        AtomicInteger runs = new AtomicInteger();

        assertThat(runner.runOnce(job, "2026-12-25", LEASE, () -> "run " + runs.incrementAndGet()))
                .isEqualTo(Outcome.SUCCEEDED);
        assertThat(runner.runOnce(job, "2026-12-25", LEASE, () -> "run " + runs.incrementAndGet()))
                .as("another copy's timer for the same day").isEqualTo(Outcome.SKIPPED);
        assertThat(runs).hasValue(1);
        assertThat(row(job).get("last_summary")).isEqualTo("run 1");

        assertThat(runner.runOnce(job, "2026-12-26", LEASE, () -> "run " + runs.incrementAndGet()))
                .isEqualTo(Outcome.SUCCEEDED);
        assertThat(runs).hasValue(2);
        assertThat(row(job)).containsEntry("last_completed_period", "2026-12-26").containsEntry("last_summary", "run 2");
    }

    @Test
    void aFailedRun_savesItsError_andKeepsThePeriodOpen_soTheNextTimerTriesItAgain() {
        String job = newJobName();
        assertThat(runner.runOnce(job, "2026-12-24", LEASE, () -> "yesterday done")).isEqualTo(Outcome.SUCCEEDED);

        Outcome failed = runner.runOnce(job, "2026-12-25", LEASE, () -> {
            throw new IllegalStateException("The database went away");
        });

        assertThat(failed).as("never thrown to the timer").isEqualTo(Outcome.FAILED);
        Map<String, Object> row = row(job);
        assertThat(row.get("last_outcome")).isEqualTo("FAILED");
        assertThat(row.get("last_error")).isEqualTo("IllegalStateException: The database went away");
        assertThat(row.get("last_summary")).isNull();
        assertThat(row.get("last_completed_period")).as("still the last period that succeeded")
                .isEqualTo("2026-12-24");

        assertThat(runner.runOnce(job, "2026-12-25", LEASE, () -> "done on the retry")).isEqualTo(Outcome.SUCCEEDED);
        assertThat(row(job)).containsEntry("last_completed_period", "2026-12-25")
                .containsEntry("last_outcome", "SUCCEEDED").containsEntry("last_error", null);
    }

    @Test
    void aLeaseStillHeld_skipsTheRun() {
        String job = newJobName();
        insertLease(job, "another-copy", "now() + interval '5 minutes'");

        AtomicInteger runs = new AtomicInteger();
        assertThat(runner.runOnce(job, "2026-12-25", LEASE, () -> "run " + runs.incrementAndGet()))
                .isEqualTo(Outcome.SKIPPED);

        assertThat(runs).hasValue(0);
        assertThat(row(job)).containsEntry("locked_by", "another-copy").containsEntry("last_outcome", "RUNNING");
    }

    @Test
    void aLeaseThatRanOut_isTakenOver_asWhenTheCopyHoldingItWasKilled() {
        String job = newJobName();
        UUID deadToken = insertLease(job, "killed-copy", "now() - interval '1 second'");

        assertThat(runner.runOnce(job, "2026-12-25", LEASE, () -> "taken over")).isEqualTo(Outcome.SUCCEEDED);

        Map<String, Object> row = row(job);
        assertThat(row.get("lock_token")).isNotEqualTo(deadToken);
        assertThat(row.get("locked_by")).isNotEqualTo("killed-copy");
        assertThat(row).containsEntry("last_outcome", "SUCCEEDED").containsEntry("last_summary", "taken over");
    }

    /**
     * A run so slow that its lease ran out and another copy took the job over: its release matches the other copy's
     * token no more, so it saves nothing (the other copy's run owns the row now).
     */
    @Test
    void aRunThatLostItsLease_savesNothing() {
        String job = newJobName();
        UUID otherCopysToken = UUID.randomUUID();

        Outcome outcome = runner.runOnce(job, "2026-12-25", LEASE, () -> {
            jdbc.update("UPDATE scheduled_job SET lock_token = ?, locked_by = 'other-copy' WHERE job_name = ?",
                    otherCopysToken, job);
            return "finished too late";
        });

        assertThat(outcome).isEqualTo(Outcome.SUCCEEDED);
        Map<String, Object> row = row(job);
        assertThat(row.get("lock_token")).isEqualTo(otherCopysToken);
        assertThat(row).containsEntry("last_outcome", "RUNNING").containsEntry("last_summary", null)
                .containsEntry("last_completed_period", null);
    }

    @Test
    void insideATransaction_theRunnerRefusesToRun() {
        String job = newJobName();
        TransactionTemplate transaction = new TransactionTemplate(transactionManager);

        assertThatThrownBy(() -> transaction.executeWithoutResult(status ->
                runner.runOnce(job, "2026-12-25", LEASE, () -> "never")))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("outside any transaction");
        assertThat(jdbc.queryForObject("SELECT count(*) FROM scheduled_job WHERE job_name = ?", Integer.class, job))
                .isZero();
    }

    @Test
    void badArguments_areRefused() {
        assertThatThrownBy(() -> runner.runOnce(" ", "2026-12-25", LEASE, () -> ""))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> runner.runOnce("x".repeat(101), "2026-12-25", LEASE, () -> ""))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> runner.runOnce("job", "2026-12-25T10:15:30.123Z", LEASE, () -> ""))
                .as("longer than the period column").isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> runner.runOnce("job", "2026-12-25", Duration.ZERO, () -> ""))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> runner.runOnce("job", null, LEASE, () -> ""))
                .isInstanceOf(NullPointerException.class);
    }

    @Test
    void aLongSummaryOrError_isCutToTheColumnSize() {
        String job = newJobName();
        runner.runOnce(job, "2026-12-25", LEASE, () -> "s".repeat(5000));
        assertThat(row(job).get("last_summary")).asString().hasSize(2000).endsWith("…");

        runner.runOnce(job, "2026-12-26", LEASE, () -> {
            throw new IllegalStateException("e".repeat(5000));
        });
        assertThat(row(job).get("last_error")).asString().hasSize(2000).startsWith("IllegalStateException: ");
    }

    /** V81's checks: an outcome the job table doesn't know, and a lease that ends before it starts, are refused. */
    @Test
    void theJobTable_refusesAnUnknownOutcome_andALeaseEndingBeforeItStarts() {
        String job = newJobName();
        assertThatThrownBy(() -> jdbc.update("INSERT INTO scheduled_job (job_name, lock_token, locked_by, locked_at, "
                        + "locked_until, last_started_at, last_outcome) VALUES (?, ?, 'x', now(), now(), now(), 'DONE')",
                job, UUID.randomUUID()))
                .isInstanceOf(DataIntegrityViolationException.class).hasMessageContaining("chk_scheduled_job_outcome");
        assertThatThrownBy(() -> jdbc.update("INSERT INTO scheduled_job (job_name, lock_token, locked_by, locked_at, "
                        + "locked_until, last_started_at, last_outcome) "
                        + "VALUES (?, ?, 'x', now(), now() - interval '1 minute', now(), 'RUNNING')",
                job, UUID.randomUUID()))
                .isInstanceOf(DataIntegrityViolationException.class).hasMessageContaining("chk_scheduled_job_lease");
    }

    // ======================================================================================================= helpers

    private String newJobName() {
        String name = "test.jobs-it." + UUID.randomUUID();
        jobNames.add(name);
        return name;
    }

    private Map<String, Object> row(String job) {
        return jdbc.queryForMap("SELECT * FROM scheduled_job WHERE job_name = ?", job);
    }

    /** Another copy's lease on {@code job}, started a minute ago and ending at {@code lockedUntilSql}. */
    private UUID insertLease(String job, String holder, String lockedUntilSql) {
        UUID token = UUID.randomUUID();
        jdbc.update("INSERT INTO scheduled_job (job_name, lock_token, locked_by, locked_at, locked_until, "
                + "last_started_at, last_outcome) VALUES (?, ?, ?, now() - interval '1 minute', " + lockedUntilSql
                + ", now() - interval '1 minute', 'RUNNING')", job, token, holder);
        return token;
    }
}
