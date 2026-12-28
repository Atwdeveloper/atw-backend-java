package in.anytimework.atwbackend.payroll.application.lookup;

import java.time.LocalDate;
import java.time.LocalTime;
import java.util.List;
import java.util.UUID;

/**
 * The published vacancies that allow overtime and still run on or after a date (payroll redesign step 1h-4, plan §18
 * AO-Q2's reverse case): when a Payroll Settings change lowers the forgotten check-out cut-off or raises the earliest
 * check-in, payroll checks each one's overtime can still be recorded and warns when it can't.
 *
 * <p>A separated interface: payroll declares it and the vacancy module implements it, because payroll may not read
 * vacancies itself (vacancy depends on payroll, and Spring Modulith refuses a cycle). Same pattern as faceauth's
 * {@code WorkerDisplayLookup}, implemented by the worker module.</p>
 */
public interface PublishedOvertimeVacancyLookup {

    /** Every PUBLISHED vacancy with overtime allowed whose end date is on or after {@code date}, by vacancy code. */
    List<OvertimeVacancy> findPublishedWithOvertimeRunningOnOrAfter(LocalDate date);

    /** One such vacancy: what the overtime reach check needs. */
    record OvertimeVacancy(UUID vacancyId, String vacancyCode, LocalTime shiftStartTime, LocalTime shiftEndTime) {
    }
}
