package in.anytimework.atwbackend.vacancy.domain;

/**
 * How often a worker engaged on a {@link Vacancy} is paid out. Never chosen by a person: the server copies it from the
 * vacancy type's {@link VacancyTypeRule} when the vacancy is saved (Salary {@code MONTHLY}; Daily, Hourly and Piece
 * Rate {@code DAILY}; plan §18 AJ-2), and it is a Tier 1 field (see {@link Vacancy}'s class Javadoc), fixed from publish
 * on, so every worker who joins is paid on the same cadence.
 *
 * <p>{@code WEEKLY} was dropped by V76 (the spec also allows weekly for Salary; an approved change). Adding a cadence
 * back is a migration: this enum, the CHECKs on {@code vacancy_type_rule} and {@code vacancy}, and the rule rows.</p>
 */
public enum PayoutFrequency {
    DAILY,
    MONTHLY
}
