package in.anytimework.atwbackend.vacancy.domain;

import org.springframework.modulith.NamedInterface;

/**
 * Which figure a {@link Vacancy}'s {@code overtimeMinimumHours} threshold - and, by extension, its
 * overtime pay - is calculated against: the worker's {@code BASIC} rate alone, or their {@code GROSS}
 * pay (basic plus the other fixed components, e.g. bonus/EL). Backs {@link Vacancy#getOvertimeBase()},
 * grouped with {@code overtimeAllowed}/{@code overtimeRateMultiplier}/{@code overtimeMinimumHours} under
 * the {@code OVERTIME_TERMS} field-config key (see {@link VacancyTypeFieldKey}) and the same Tier 1 lock
 * as the rest of {@link Vacancy}'s pay structure (see {@link Vacancy#updatePayStructure}).
 *
 * <p>Nullable on the entity, like every other overtime-related column - only meaningful once
 * {@code overtimeAllowed} is {@code true}.</p>
 *
 * <p>Explicitly annotated {@code @NamedInterface("api")} even though it lives in {@code vacancy.domain}
 * (not the {@code vacancy.application.lookup} named-interface package) - {@code
 * VacancyAssignmentSummary.overtimeBase()} carries this type, and from this phase the attendance module's
 * payroll-credit sweep orchestrator ({@code attendance.application.PayrollCreditSweepService}) reads its
 * VALUE (to translate into the payroll engine's own plain {@code "BASIC"}/{@code "GROSS"} string - see
 * {@code payroll.application.lookup.PayrollIngestionRequest#overtimeBase}'s own Javadoc), the first
 * cross-module code ever to actually act on it rather than merely pass it through opaquely. Same precedent
 * as {@code VacancyType}'s own identical annotation - see that enum's Javadoc for the full reasoning.
 * Without this, {@code ModularityTests} fails.</p>
 */
@NamedInterface("api")
public enum WageBase {
    BASIC,
    GROSS
}
