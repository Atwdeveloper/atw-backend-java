package in.anytimework.atwbackend.vacancy.domain;

/**
 * Status of one {@link VacancyApplication} row - the DECISION outcome, which never changes again once
 * reached (see {@link VacancyApplication}'s class Javadoc for why "is the assignment still active" is a
 * SEPARATE fact, read from {@code assignmentEndedAt} instead, not from this field). {@code PENDING} is
 * the DB default (a fresh application/pending-assignment not yet decided); {@code ACCEPTED} is the only
 * value with real backend meaning so far - {@code uq_vacancy_application_vacancy_worker_accepted} (a
 * partial unique index) enforces at most one CURRENTLY ACTIVE ({@code ACCEPTED} and not yet ended) row
 * per (vacancy, worker) pair, not "at most one ACCEPTED ever" - see
 * {@code V52__vacancy_application_assignment.sql}'s own comment for why that index was corrected to
 * also require {@code assignment_ended_at IS NULL} once an accepted assignment could end and the slot
 * be refilled. {@code REJECTED}/{@code WITHDRAWN} are named directly in {@code V45__vacancy.sql}'s own
 * migration comment ("withdrawn/rejected then re-applied") as the other historical outcomes a row can
 * end up in; no service transitions a row into either of them this round - only the direct-assign
 * ({@code ACCEPTED}) and removal paths are built (see {@code VacancyApplicationService}).
 */
public enum VacancyApplicationStatus {
    PENDING,
    ACCEPTED,
    REJECTED,
    WITHDRAWN
}
