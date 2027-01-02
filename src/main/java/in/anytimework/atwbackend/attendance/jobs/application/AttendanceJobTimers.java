package in.anytimework.atwbackend.attendance.jobs.application;

import in.anytimework.atwbackend.shared.config.ClockConfig;
import in.anytimework.atwbackend.shared.scheduling.ScheduledJobRunner;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import java.time.Clock;
import java.time.Duration;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;

/**
 * The timers of the attendance background jobs ({@link AttendanceJobs}; payroll redesign step 1h-4). Every app copy's
 * timer fires; {@link ScheduledJobRunner} lets one copy run each period and the others skip it. Times are India time
 * ({@link ClockConfig#ZONE_ID}), whatever the server's own zone.
 *
 * <ul>
 *   <li>{@code atw.jobs.forgotten-checkouts-cron} (default 5 minutes past every hour): the forgotten check-outs, once
 *       per hour.</li>
 *   <li>{@code atw.jobs.nightly-cron} (default every hour from 01:00 to 06:00): the nightly job, once per date. The
 *       01:00 run does it; the later ones skip, unless it failed or no copy was up at 01:00, so a missed night is caught
 *       up by 06:00.</li>
 * </ul>
 *
 * <p>Off when {@code atw.jobs.enabled=false} (the test and seed profiles): the jobs then run only when called.</p>
 */
@Component
@ConditionalOnProperty(name = "atw.jobs.enabled", havingValue = "true", matchIfMissing = true)
class AttendanceJobTimers {

    /** The hourly job's period: the India-time hour, e.g. {@code 2026-12-25T10}. */
    private static final DateTimeFormatter HOUR = DateTimeFormatter.ofPattern("yyyy-MM-dd'T'HH");

    /** Longer than the hourly job ever takes, shorter than the hour, so a killed run is retried the next hour. */
    static final Duration FORGOTTEN_CHECKOUTS_LEASE = Duration.ofMinutes(50);

    /** Longer than the nightly job is expected to take; a killed run is retried by the catch-up timers. */
    static final Duration NIGHTLY_LEASE = Duration.ofHours(2);

    private final AttendanceJobs jobs;
    private final ScheduledJobRunner runner;
    private final Clock clock;

    AttendanceJobTimers(AttendanceJobs jobs, ScheduledJobRunner runner, Clock clock) {
        this.jobs = jobs;
        this.runner = runner;
        this.clock = clock;
    }

    @Scheduled(cron = "${atw.jobs.forgotten-checkouts-cron}", zone = ClockConfig.ZONE_ID)
    void forgottenCheckouts() {
        runner.runOnce(AttendanceJobs.FORGOTTEN_CHECKOUTS_JOB, LocalDateTime.now(clock).format(HOUR),
                FORGOTTEN_CHECKOUTS_LEASE, jobs::flagClosedCheckOuts);
    }

    @Scheduled(cron = "${atw.jobs.nightly-cron}", zone = ClockConfig.ZONE_ID)
    void nightly() {
        runner.runOnce(AttendanceJobs.NIGHTLY_JOB, LocalDate.now(clock).toString(), NIGHTLY_LEASE, jobs::runNightly);
    }
}
