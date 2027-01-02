package in.anytimework.atwbackend.attendance.application;

import in.anytimework.atwbackend.payroll.application.lookup.FestivalLookup;
import in.anytimework.atwbackend.payroll.application.lookup.FestivalLookup.FestivalDay;
import in.anytimework.atwbackend.payroll.application.lookup.PayrollCreditIngestionService;
import in.anytimework.atwbackend.payroll.application.lookup.PayrollIngestionRequest;
import in.anytimework.atwbackend.payroll.application.lookup.PayrollIngestionRequest.Day;
import in.anytimework.atwbackend.payroll.application.lookup.PayrollIngestionRequest.DayKind;
import in.anytimework.atwbackend.payroll.application.lookup.PayrollIngestionRequest.Shift;
import in.anytimework.atwbackend.payroll.application.lookup.PayrollIngestionRequest.Trial;
import in.anytimework.atwbackend.payroll.paystructure.domain.PayStructureType;
import in.anytimework.atwbackend.vacancy.application.lookup.ShiftCalendar;
import in.anytimework.atwbackend.vacancy.application.lookup.VacancyAssignmentSummary;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

/**
 * The company festival calendar as attendance reads it (payroll redesign step 2f, plan §18 AY). A festival is a day off
 * like a week-off: no absence is recorded for it and it never counts toward auto-exit (AY-5, AY-7); a Salary worker is
 * paid it whether or not they come; a day-1 check waits for the first day that is neither a week-off nor a festival
 * (AY-7). Festivals are entered for tomorrow or later and are locked from their date, so a date's answer never changes
 * once the date has started.
 */
@Component
public class FestivalCalendar {

    private static final Logger log = LoggerFactory.getLogger(FestivalCalendar.class);

    /** How far past day 1 the first working day is looked for among the festivals (a year: festivals are few). */
    static final int FIRST_WORKING_DAY_HORIZON_DAYS = 400;

    private final FestivalLookup festivals;
    private final PayrollCreditIngestionService payroll;
    private final Clock clock;

    public FestivalCalendar(FestivalLookup festivals, PayrollCreditIngestionService payroll, Clock clock) {
        this.festivals = festivals;
        this.payroll = payroll;
        this.clock = clock;
    }

    /** The festivals that cover the assignment's vacancy from {@code from} to {@code to}; empty when from is after to. */
    Map<LocalDate, FestivalDay> between(VacancyAssignmentSummary assignment, LocalDate from, LocalDate to) {
        if (from == null || to == null || from.isAfter(to)) {
            return Map.of();
        }
        return festivals.festivals(assignment.companyId(), assignment.vacancyId(), assignment.companyAddressId(), from,
                to);
    }

    /** The festival that covers the assignment's vacancy on {@code date}, if any. */
    public Optional<FestivalDay> on(VacancyAssignmentSummary assignment, LocalDate date) {
        return Optional.ofNullable(between(assignment, date, date).get(date));
    }

    /** Whether {@code date} is a day off for the assignment: one of its week-off days, or a festival. */
    boolean dayOff(VacancyAssignmentSummary assignment, LocalDate date) {
        return assignment.weekOffDays().contains(date.getDayOfWeek()) || on(assignment, date).isPresent();
    }

    /**
     * The festivals crediting may need for an assignment's context: from day 1 to its last employed day, or to tomorrow
     * when that is later or unknown (crediting never reaches a date after today).
     */
    Map<LocalDate, FestivalDay> forCrediting(VacancyAssignmentSummary assignment, LocalDate firstEmployedDay,
                                             LocalDate lastEmployedDay) {
        LocalDate tomorrow = LocalDate.now(clock).plusDays(1);
        LocalDate to = lastEmployedDay != null && lastEmployedDay.isBefore(tomorrow) ? lastEmployedDay : tomorrow;
        return between(assignment, firstEmployedDay, to);
    }

    /**
     * The first working day of the employed days ({@link VacancyAssignmentSummary#firstWorkingDay}) that is no festival
     * either (AY-7: when day 1 is a festival, the day-1 check waits for the next working day); {@code null} when there
     * is none before the vacancy's end.
     */
    public LocalDate firstWorkingDay(VacancyAssignmentSummary assignment) {
        ZoneId zone = clock.getZone();
        LocalDate day = assignment.firstWorkingDay(zone);
        if (day == null) {
            return null;
        }
        LocalDate horizon = assignment.firstEmployedDay(zone).plusDays(FIRST_WORKING_DAY_HORIZON_DAYS);
        LocalDate end = assignment.vacancyEndDate();
        Map<LocalDate, FestivalDay> days = between(assignment, day, end != null && end.isBefore(horizon) ? end : horizon);
        while (day != null && days.containsKey(day)) {
            day = ShiftCalendar.firstWorkingDayOnOrAfter(day.plusDays(1), assignment.weekOffDays());
            if (day != null && end != null && day.isAfter(end)) {
                return null;
            }
        }
        return day;
    }

    /**
     * Whether a worked week-off of the assignment needs its Week-off Work decision opened, in the Manual week-off mode
     * (AY-8): always on a week-off that is no festival; on a festival only when the week-off extra pays more than the
     * festival's (payroll compares the two on one whole shift of the day, Piece Rate on one unit), else the day pays
     * Festival Work at once and asks nothing. When payroll can't compare them (a missing rule, say), the decision is
     * opened as before.
     *
     * @param attendanceId the worked day's row
     * @param checkInAt    its check-in
     */
    boolean weekOffWorkNeedsApproval(VacancyAssignmentSummary assignment, LocalDate date, UUID attendanceId,
                                     Instant checkInAt) {
        Optional<FestivalDay> festival = on(assignment, date);
        if (festival.isEmpty()) {
            return true;
        }
        PayStructureType type = PayStructureType.valueOf(assignment.vacancyType().name());
        Shift shift = AttendanceService.shiftOf(assignment);
        Day wholeShift = new Day(date, DayKind.WORKED, true, attendanceId, checkInAt, checkInAt, null,
                type == PayStructureType.PIECE_RATE ? BigDecimal.ONE : null, Math.toIntExact(shift.spanMinutes()), true,
                festival.get().festivalId(), true);
        try {
            return payroll.weekOffWorkPaysMoreThanFestival(new PayrollIngestionRequest(
                    assignment.vacancyApplicationId(), assignment.vacancyId(), assignment.workerId(),
                    assignment.companyId(), assignment.designationId(), assignment.companyAddressId(), type,
                    assignment.payRate(), shift, assignment.overtimeAllowed(), Trial.NONE, wholeShift));
        } catch (RuntimeException e) {
            // Payroll answers true on its own failures; this catches its transaction failing to end (a read inside it
            // marked it rollback-only), which must never fail the check-in or entry that asked.
            log.warn("Couldn't compare Week-off Work with Festival Work for assignment {} on {}, so its week-off"
                    + " decision is asked", assignment.vacancyApplicationId(), date, e);
            return true;
        }
    }
}
