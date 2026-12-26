package in.anytimework.atwbackend.payroll.changenotice.application;

import in.anytimework.atwbackend.shared.config.ClockConfig;
import in.anytimework.atwbackend.shared.scheduling.ScheduledJobRunner;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import java.time.Clock;
import java.time.Duration;
import java.time.LocalDate;

/**
 * The timer of the change-notice reminders ({@link ChangeNoticeService#sendDueReminders}; payroll redesign step 2d):
 * {@code atw.jobs.change-notice-reminders-cron} (default 09:00 every day, India time). Every app copy's timer fires;
 * {@link ScheduledJobRunner} lets one copy run each date and the others skip it.
 *
 * <p>Off when {@code atw.jobs.enabled=false} (the test and seed profiles): the reminders then run only when called.
 * Off too when {@code atw.payroll.change-notices.enabled=false} (the change-notice switch): no reminder runs.</p>
 */
@Component
@ConditionalOnProperty(name = {"atw.jobs.enabled", "atw.payroll.change-notices.enabled"}, havingValue = "true",
        matchIfMissing = true)
class ChangeNoticeReminderTimer {

    /** The job's name in {@code scheduled_job}. */
    static final String JOB_NAME = "payroll.change-notice-reminders";

    /** Longer than the reminders ever take; a killed run is retried by the next day's run. */
    static final Duration LEASE = Duration.ofHours(1);

    private final ChangeNoticeService service;
    private final ScheduledJobRunner runner;
    private final Clock clock;

    ChangeNoticeReminderTimer(ChangeNoticeService service, ScheduledJobRunner runner, Clock clock) {
        this.service = service;
        this.runner = runner;
        this.clock = clock;
    }

    @Scheduled(cron = "${atw.jobs.change-notice-reminders-cron}", zone = ClockConfig.ZONE_ID)
    void sendDueReminders() {
        LocalDate today = LocalDate.now(clock);
        runner.runOnce(JOB_NAME, today.toString(), LEASE, () -> service.sendDueReminders(today));
    }
}
