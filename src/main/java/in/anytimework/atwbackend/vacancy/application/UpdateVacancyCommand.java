package in.anytimework.atwbackend.vacancy.application;

import in.anytimework.atwbackend.vacancy.domain.PayoutFrequency;
import in.anytimework.atwbackend.vacancy.domain.VacancyType;
import in.anytimework.atwbackend.vacancy.domain.WageBase;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalTime;
import java.util.List;
import java.util.UUID;

/**
 * The full desired new state of every field a vacancy update is allowed to ever touch - a complete
 * replacement, not a partial PATCH (every field is always present; there is no "null means leave
 * unchanged" convention here). Deliberately excludes {@code companyId} (permanently immutable after
 * creation - {@link in.anytimework.atwbackend.vacancy.domain.Vacancy} has no mutator for it at all),
 * {@code vacancyCode}/{@code status} (their own dedicated lifecycle, never a plain field edit), and
 * {@code headcountFilled} (system-maintained only - see {@code Vacancy}'s class Javadoc: "NEVER directly
 * settable by any update request").
 *
 * <p><strong>{@code VacancyService.update} is the single enforcement point for every field-locking rule</strong>
 * described on {@link in.anytimework.atwbackend.vacancy.domain.Vacancy}'s class Javadoc - this record
 * itself carries no annotations and enforces nothing; it is simply "every field {@code update} might
 * legally change", grouped the same way the entity's own mutators are grouped:</p>
 * <ul>
 *   <li>Tier 1 (locks forever once {@code PUBLISHED}): {@code designationId}, {@code companyAddressId},
 *       {@code vacancyType}, {@code shiftStartTime}, {@code shiftEndTime}, {@code lunchDurationMinutes},
 *       {@code lunchPaid}, {@code foodProvided}, {@code weekOffDays}, {@code overtimeAllowed},
 *       {@code overtimeRateMultiplier}, {@code overtimeMinimumHours}, {@code overtimeBase},
 *       {@code payoutFrequency}, {@code bonusPercent}, {@code elAmount}, {@code transportSafetyConfirmed}.</li>
 *   <li>Tier 2 (locks only once {@code PUBLISHED} <em>and</em> a first applicant has joined):
 *       {@code startDate}, {@code trialPeriodDays}, {@code trialPeriodHours}, {@code trialPeriodPaid},
 *       {@code autoRefillEnabled}, {@code minimumRating}, {@code nightAllowanceAmount}.</li>
 *   <li>Directional once {@code PUBLISHED} (freely bidirectional while {@code DRAFT}): {@code payRate}
 *       (increase-only), {@code headcountRequired} (increase-only, and never below
 *       {@code headcountFilled} - that floor applies in every status, not only once published),
 *       {@code endDate} (extend-only, never earlier).</li>
 * </ul>
 *
 * <p>{@code weekOffDays}: see {@link CreateVacancyCommand}'s identical note on why this is a
 * {@link List}{@code <String>} of raw, not-yet-validated day names rather than the entity's own
 * {@code String[]} or a richer {@code Set<DayOfWeek>} - the service must see the raw submitted value to
 * validate its format itself before comparing it against the persisted value for the lock-tier check.</p>
 */
public record UpdateVacancyCommand(
        UUID designationId,
        UUID companyAddressId,
        VacancyType vacancyType,
        LocalTime shiftStartTime,
        LocalTime shiftEndTime,
        int lunchDurationMinutes,
        boolean lunchPaid,
        boolean foodProvided,
        List<String> weekOffDays,
        boolean overtimeAllowed,
        BigDecimal overtimeRateMultiplier,
        Integer overtimeMinimumHours,
        WageBase overtimeBase,
        PayoutFrequency payoutFrequency,
        BigDecimal bonusPercent,
        BigDecimal elAmount,
        boolean transportSafetyConfirmed,
        LocalDate startDate,
        Integer trialPeriodDays,
        Integer trialPeriodHours,
        boolean trialPeriodPaid,
        boolean autoRefillEnabled,
        BigDecimal minimumRating,
        BigDecimal nightAllowanceAmount,
        BigDecimal payRate,
        int headcountRequired,
        LocalDate endDate
) {
}
