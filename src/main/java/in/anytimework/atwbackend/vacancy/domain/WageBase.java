package in.anytimework.atwbackend.vacancy.domain;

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
 */
public enum WageBase {
    BASIC,
    GROSS
}
