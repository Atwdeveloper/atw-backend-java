package in.anytimework.atwbackend.payroll.application.lookup;

import java.math.BigDecimal;
import java.time.DayOfWeek;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalTime;
import java.util.Set;
import java.util.UUID;

/**
 * Everything {@link PayrollCreditIngestionService#ingestWorkingDay} needs for ONE assignment's ONE
 * working calendar day - deliberately built from ONLY plain types ({@code java.*}/{@code BigDecimal}/
 * {@code UUID}), never {@code vacancy.application.lookup.VacancyAssignmentSummary} or {@code
 * attendance.application.lookup.AttendanceFactSummary} directly, even though those two records carry
 * almost the same information.
 *
 * <p><strong>Why this duplication exists - read before "simplifying" it away.</strong> {@code
 * vacancy.application.VacancyService} already depends on this module (for
 * {@link PayrollRateLookupService}/{@link PayComponentLookupService}), and {@code
 * attendance.application.AttendanceService}/{@code AttendanceSettingService} already depend on it too (for
 * {@link PayrollRateLookupService}). If THIS module's own code referenced either module's lookup types in
 * return position, Spring Modulith would detect a forbidden CYCLE (payroll -&gt; vacancy -&gt; payroll,
 * and payroll -&gt; attendance -&gt; payroll) - confirmed by actually introducing both and watching
 * {@code ModularityTests} fail with exactly that cycle, not guessed. Mirrors {@code
 * payroll.application.DeductionService}'s own, identical-reasoning refusal to depend on {@code
 * vacancy.application.lookup.VacancyAssignmentLookupService} for its "whole vacancy" bulk-selection need
 * (see that class's own Javadoc) - this is the SAME boundary, hit a second time by a second module.</p>
 *
 * <p>The only module allowed to construct and pass this record is the attendance module's own sweep
 * orchestrator ({@code attendance.application.PayrollCreditSweepService}) - it is the one place in this
 * codebase that already legally depends on BOTH {@code vacancy.application.lookup} (for the assignment
 * schedule/pay-structure) AND this module (for rate lookups), so it is the correct, acyclic place to
 * translate those two modules' own rich types into this plain shape before calling across the boundary.
 * {@code vacancyType}/{@code overtimeBase} are passed as the enum's own {@code name()} string rather than
 * {@code vacancy.domain.VacancyType}/{@code WageBase} themselves, for the identical cycle-avoidance
 * reason.</p>
 */
public record PayrollIngestionRequest(
        UUID vacancyApplicationId,
        UUID workerId,
        UUID companyId,
        UUID designationId,
        UUID companyAddressId,
        UUID attendanceId,
        LocalDate creditDate,
        /** {@code "SALARY"}, {@code "DAILY"}, {@code "HOURLY"} or {@code "PIECE_RATE"}. */
        String vacancyType,
        LocalTime shiftStartTime,
        LocalTime shiftEndTime,
        Set<DayOfWeek> weekOffDays,
        BigDecimal payRate,
        /** SALARY-only input - see {@code PayrollSettingKey.DEFAULT_BONUS_PERCENT}'s own Javadoc for why this is never read for the other types. */
        BigDecimal bonusPercent,
        /** SALARY-only input, already a flat MONTHLY rupee figure - see {@code PayrollSettingKey.DEFAULT_EL_PERCENT}'s own Javadoc. */
        BigDecimal elAmount,
        boolean overtimeAllowed,
        BigDecimal overtimeRateMultiplier,
        /** {@code "BASIC"} or {@code "GROSS"} (the enum's own {@code name()}), or {@code null} when overtime is not allowed at all. */
        String overtimeBase,
        Integer trialPeriodDays,
        Integer trialPeriodHours,
        /** The vacancy's own configured flag - whether its trial window pays the worker regardless of pass/fail outcome. Drives the hold/release/forfeit rule together with {@link #trialPassed} - see {@code payroll.domain.PayrollCreditStatus#HELD}'s own Javadoc. */
        boolean trialPeriodPaid,
        /** Whether {@code attendance.application.AttendanceService#isTrialPassed} currently reports this assignment's trial as passed - re-evaluated fresh by the sweep orchestrator every call, never cached. Meaningless (ignored) when {@link #trialPeriodPaid} is {@code true}, since nothing is ever held in that case. */
        boolean trialPassed,
        Instant assignmentStartedAt,
        /**
         * {@code true} for an {@code ON_LEAVE_PAID} day - no real check-in/check-out exists for one (the
         * worker did not come in at all), so {@link #checkInAt}/{@link #checkOutAt} are both {@code null}
         * and an HOURLY credit's regular minutes default to the FULL scheduled shift instead of a measured
         * duration. {@code false} for an ordinary {@code PRESENT} day.
         */
        boolean onLeavePaid,
        Instant checkInAt,
        Instant checkOutAt,
        /** Copied verbatim from the source attendance row - see {@code Attendance#overtimeMinutes}'s own Javadoc. Null/zero means no overtime credit this day. */
        Integer overtimeMinutes,
        /** PIECE_RATE-only input: the admin-recorded, approved units-completed count for this day (see {@code attendance.application.ManualAttendanceService#recordUnitsCompleted}) - null and never read for any other vacancy type. */
        BigDecimal unitsCompleted
) {
}
