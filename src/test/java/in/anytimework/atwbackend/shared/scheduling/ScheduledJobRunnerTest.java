package in.anytimework.atwbackend.shared.scheduling;

import org.junit.jupiter.api.Test;
import org.springframework.jdbc.CannotGetJdbcConnectionException;
import org.springframework.jdbc.core.JdbcTemplate;

import java.time.Duration;
import java.util.concurrent.atomic.AtomicBoolean;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.startsWith;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * {@link ScheduledJobRunner} when the database can't be reached (review of payroll redesign step 1h-4; Azure dev's
 * database is stopped at night): the timers must not throw. Everything else about the runner runs against the real
 * database in {@link ScheduledJobRunnerIntegrationTest}.
 */
class ScheduledJobRunnerTest {

    private final JdbcTemplate jdbc = mock(JdbcTemplate.class);
    private final ScheduledJobRunner runner = new ScheduledJobRunner(jdbc);

    /** No claim, no run: the task isn't started, a warning is logged and the run counts as failed. */
    @Test
    void aClaimTheDatabaseRefuses_failsTheRun_withoutStartingTheTask_orThrowing() {
        when(jdbc.update(startsWith("INSERT INTO scheduled_job"), any(Object[].class)))
                .thenThrow(new CannotGetJdbcConnectionException("Connection refused"));
        AtomicBoolean ran = new AtomicBoolean();

        ScheduledJobRunner.Outcome outcome = runner.runOnce("test.unit", "2026-12-25", Duration.ofMinutes(5), () -> {
            ran.set(true);
            return "ran";
        });

        assertThat(outcome).isEqualTo(ScheduledJobRunner.Outcome.FAILED);
        assertThat(ran).isFalse();
    }

    /** The work ran; only its row can't be updated: the outcome is still returned and nothing is thrown. */
    @Test
    void aReleaseTheDatabaseRefuses_keepsTheRunsOutcome_withoutThrowing() {
        when(jdbc.update(startsWith("INSERT INTO scheduled_job"), any(Object[].class))).thenReturn(1);
        when(jdbc.update(startsWith("UPDATE scheduled_job"), any(Object[].class)))
                .thenThrow(new CannotGetJdbcConnectionException("Connection refused"));

        assertThat(runner.runOnce("test.unit", "2026-12-25", Duration.ofMinutes(5), () -> "done"))
                .isEqualTo(ScheduledJobRunner.Outcome.SUCCEEDED);
        assertThat(runner.runOnce("test.unit", "2026-12-26", Duration.ofMinutes(5), () -> {
            throw new IllegalStateException("broken");
        })).isEqualTo(ScheduledJobRunner.Outcome.FAILED);
    }
}
