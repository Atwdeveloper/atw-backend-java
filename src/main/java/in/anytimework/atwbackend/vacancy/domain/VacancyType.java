package in.anytimework.atwbackend.vacancy.domain;

import org.springframework.modulith.NamedInterface;

/**
 * How a {@link Vacancy}'s {@code payRate} is structured. Each type has fixed rules ({@link VacancyTypeRule}: its
 * payout frequency) and its own Pay Structure, whose active components decide the pay fields of the vacancy form; the
 * type also decides how {@code payRate} is converted to an hourly-equivalent figure for the statutory minimum-wage
 * comparison at publish time.
 *
 * <p>Every type is now compared against the minimum wage floor at publish time (closing the Phase 1 gap
 * this Javadoc used to flag) - see the application-layer publish logic for the exact per-type hourly-
 * equivalent formula: {@code SALARY} divides by both the standard month-days and normal working-day-hours
 * constants, {@code DAILY} divides by the hours constant only, {@code HOURLY} is unchanged. {@code
 * PIECE_RATE} is the one exception that is never hard-blocked - a piece rate has no time basis to convert
 * cleanly (pieces/hour varies per worker), so its "hourly-equivalent" is surfaced only as an informational
 * figure (the raw rate, unchanged) for a human to judge, never a publish-blocking comparison; real
 * piece-rate wage compliance is checked later against actual output once attendance/payroll exist.</p>
 *
 * <p>Explicitly annotated {@code @NamedInterface("api")} even though it lives in {@code vacancy.domain}
 * (not the {@code vacancy.application.lookup} named-interface package) - {@code
 * VacancyAssignmentSummary.vacancyType()} (the attendance module's one legitimate reason to know a
 * vacancy's pay-structure type, for the SALARY-only EL-eligibility rule) takes this type, so any other
 * module calling that lookup necessarily references this enum too. Same precedent as {@code
 * payroll.settings.domain.PayrollSettingKey}'s identical annotation - see that enum's own Javadoc for the full
 * reasoning. Without this, {@code ApplicationModules.verify()} fails.</p>
 */
@NamedInterface("api")
public enum VacancyType {
    SALARY,
    DAILY,
    HOURLY,
    PIECE_RATE
}
