package in.anytimework.atwbackend.shared.outbox;

import in.anytimework.atwbackend.shared.config.ClockConfig;
import in.anytimework.atwbackend.shared.scheduling.ScheduledJobRunner;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import java.time.Clock;
import java.time.Duration;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;

/**
 * The outbox job's timer ({@link OutboxMaintenance}; payroll redesign step 1h-4): {@code atw.jobs.outbox-cron},
 * default every 15 minutes, India time. One app copy runs each tick ({@link ScheduledJobRunner}; the period is the
 * tick's minute). Off when {@code atw.jobs.enabled=false} (the test and seed profiles).
 */
@Component
@ConditionalOnProperty(name = "atw.jobs.enabled", havingValue = "true", matchIfMissing = true)
class OutboxMaintenanceJob {

    static final String JOB_NAME = "outbox.maintenance";

    /** Longer than a run ever takes, shorter than the gap between two ticks. */
    static final Duration LEASE = Duration.ofMinutes(10);

    /** The period: the India-time minute the tick fired in, e.g. {@code 2026-12-25T10:15}. */
    private static final DateTimeFormatter MINUTE = DateTimeFormatter.ofPattern("yyyy-MM-dd'T'HH:mm");

    private final OutboxMaintenance maintenance;
    private final ScheduledJobRunner runner;
    private final Clock clock;

    OutboxMaintenanceJob(OutboxMaintenance maintenance, ScheduledJobRunner runner, Clock clock) {
        this.maintenance = maintenance;
        this.runner = runner;
        this.clock = clock;
    }

    @Scheduled(cron = "${atw.jobs.outbox-cron}", zone = ClockConfig.ZONE_ID)
    void run() {
        runner.runOnce(JOB_NAME, LocalDateTime.now(clock).format(MINUTE), LEASE, maintenance::run);
    }
}
