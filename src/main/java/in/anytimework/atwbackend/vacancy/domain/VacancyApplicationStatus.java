package in.anytimework.atwbackend.vacancy.domain;

/**
 * Status of one {@link VacancyApplication} row. {@code PENDING} is the DB default (a fresh
 * application/pending-assignment not yet decided); {@code ACCEPTED} is the only value with real
 * backend meaning this phase - it is what {@code uq_vacancy_application_vacancy_worker_accepted}
 * (a partial unique index) enforces at most one of, per (vacancy, worker) pair. {@code REJECTED}/
 * {@code WITHDRAWN} are named directly in {@code V45__vacancy.sql}'s own migration comment ("withdrawn/
 * rejected then re-applied") as the other historical outcomes a row can end up in.
 *
 * <p><strong>Phase 2 scope note:</strong> this entity is schema-only this phase (see
 * {@link VacancyApplication}'s class Javadoc) - no service sets or transitions this status yet; the
 * real direct-assign/application workflow (e.g. whether a true "pending" state is ever reachable at
 * all, or every row Phase 2 writes is already decided) is confirmed design, not assumed here.</p>
 */
public enum VacancyApplicationStatus {
    PENDING,
    ACCEPTED,
    REJECTED,
    WITHDRAWN
}
