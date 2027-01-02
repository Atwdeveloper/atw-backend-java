package in.anytimework.atwbackend.attendance.application;

import in.anytimework.atwbackend.payroll.application.lookup.FestivalLookup;
import in.anytimework.atwbackend.payroll.application.lookup.PayrollCreditIngestionService;

import java.time.Clock;

import static org.mockito.Mockito.mock;

/** Festival calendars for unit tests (payroll redesign step 2f). */
public final class FestivalCalendarFixtures {

    private FestivalCalendarFixtures() {
    }

    /** A calendar with no festival at all: every day is what it was before step 2f. */
    public static FestivalCalendar none(Clock clock) {
        return new FestivalCalendar(mock(FestivalLookup.class), mock(PayrollCreditIngestionService.class), clock);
    }
}
