package in.anytimework.atwbackend.vacancy.application.lookup;

import in.anytimework.atwbackend.vacancy.domain.PayoutFrequency;
import in.anytimework.atwbackend.vacancy.domain.VacancyType;

import java.math.BigDecimal;
import java.time.DayOfWeek;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalTime;
import java.util.Set;
import java.util.UUID;

/**
 * The single, cross-module-safe view of one {@code vacancy_application} row plus every field of its
 * owning {@code Vacancy} that another module has needed so far - attendance's online check-in/check-out/
 * absence-derivation/trial-tracking engine, its manual-entry/leave/report side, and now the payroll
 * engine's per-credit wage computation. Consolidates what were, until this phase, two independently-grown
 * near-duplicate records ({@code VacancyScheduleSummary}, {@code VacancyApplicationSummary}) - both
 * originally built by separate concurrently-running agents against one shared schema contract with no way
 * to coordinate mid-task (see the former {@code Attendance}/{@code AttendanceFact} entity duplication for
 * the identical situation, resolved the same way). A third near-duplicate for payroll's own needs would
 * have repeated the same mistake, so this consolidation folds all three call sites onto one record instead.
 *
 * <p>Deliberately a flattened, denormalized shape (never a nested "give me the Vacancy" object) - every
 * field here answers one specific external question a consuming module has needed answered; a field this
 * record doesn't carry is one no consumer has needed yet, not an oversight.</p>
 *
 * <p>{@code designationId}/{@code companyAddressId} were ADDED this phase, appended last to minimize the
 * diff against every existing positional-constructor call site: the payroll-credit engine must resolve
 * minimum wage and the pf/esic/gratuity-enabled toggles the SAME way {@code VacancyService.publish} does
 * (designation's {@code skillCategoryId} + the posting address's {@code stateId}), and neither id was
 * previously exposed here. Both are plain UUIDs into other modules, same convention as every other id
 * field on this record.</p>
 *
 * <p>Payroll redesign step 1e removed the old per-vacancy bonus %, EL and overtime multiplier/minimum hours/base:
 * they are the vacancy's locked pay terms in payroll now (overtime's "starts after" hours through
 * {@code VacancyPayTermsService.overtimeStartsAfterHours}).</p>
 */
public record VacancyAssignmentSummary(
        UUID vacancyApplicationId,
        UUID vacancyId,
        UUID workerId,
        UUID companyId,
        /** {@code status == ACCEPTED && assignmentEndedAt == null} - see {@code VacancyApplication}'s own class Javadoc. */
        boolean active,
        /** When this ACCEPTED assignment began (the application's {@code respondedAt}, falling back to {@code createdAt}). */
        Instant assignmentStartedAt,
        VacancyType vacancyType,
        LocalTime shiftStartTime,
        LocalTime shiftEndTime,
        Set<DayOfWeek> weekOffDays,
        BigDecimal payRate,
        boolean overtimeAllowed,
        PayoutFrequency payoutFrequency,
        Integer trialPeriodDays,
        Integer trialPeriodHours,
        boolean trialPeriodPaid,
        boolean autoRefillEnabled,
        LocalDate vacancyEndDate,
        UUID designationId,
        UUID companyAddressId
) {
}
