package in.anytimework.atwbackend.payroll.changenotice.application;

import in.anytimework.atwbackend.shared.scheduling.ScheduledJobRunner;
import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;

import java.time.Clock;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;

/**
 * The change-notice switch ({@code atw.payroll.change-notices.enabled}, payroll redesign step 2d): on unless set to
 * false; off, neither {@link ChangeNoticeListener} (no notice is recorded or emailed) nor
 * {@link ChangeNoticeReminderTimer} (no reminder runs) is started. The timer also needs {@code atw.jobs.enabled}.
 *
 * <p>Each case starts only these two beans in a small Spring context, with the service, the job runner and the clock
 * as stand-ins: what is checked is which beans Spring starts, not what they do.</p>
 */
class ChangeNoticeSwitchTest {

    private final ApplicationContextRunner contexts = new ApplicationContextRunner()
            .withBean(ChangeNoticeService.class, () -> mock(ChangeNoticeService.class))
            .withBean(ScheduledJobRunner.class, () -> mock(ScheduledJobRunner.class))
            .withBean(Clock.class, Clock::systemUTC)
            .withUserConfiguration(ChangeNoticeListener.class, ChangeNoticeReminderTimer.class);

    @Test
    void onUnlessSetOtherwise_theListenerAndTheTimerStart() {
        contexts.run(context -> {
            assertThat(context).hasNotFailed();
            assertThat(context).hasSingleBean(ChangeNoticeListener.class);
            assertThat(context).hasSingleBean(ChangeNoticeReminderTimer.class);
        });
        contexts.withPropertyValues("atw.payroll.change-notices.enabled=true", "atw.jobs.enabled=true")
                .run(context -> {
                    assertThat(context).hasSingleBean(ChangeNoticeListener.class);
                    assertThat(context).hasSingleBean(ChangeNoticeReminderTimer.class);
                });
    }

    @Test
    void off_neitherTheListenerNorTheTimerStarts() {
        contexts.withPropertyValues("atw.payroll.change-notices.enabled=false").run(context -> {
            assertThat(context).hasNotFailed();
            assertThat(context).doesNotHaveBean(ChangeNoticeListener.class);
            assertThat(context).doesNotHaveBean(ChangeNoticeReminderTimer.class);
        });
    }

    @Test
    void withTheJobsOff_onlyTheTimerStops() {
        contexts.withPropertyValues("atw.jobs.enabled=false").run(context -> {
            assertThat(context).hasNotFailed();
            assertThat(context).hasSingleBean(ChangeNoticeListener.class);
            assertThat(context).doesNotHaveBean(ChangeNoticeReminderTimer.class);
        });
    }
}
