package in.anytimework.atwbackend.vacancy.domain;

/**
 * How a {@link VacancyApplication} row came to exist: a worker applying themselves, versus an admin
 * directly assigning them to a published vacancy.
 *
 * <p>Wired to a real {@code source} column (see {@code V52__vacancy_application_assignment.sql}) - a
 * deliberate choice over deriving it from {@code assignedByAdminId}'s nullability (the other option V45
 * flagged): a derived "null means worker-applied" reading would silently break the moment any future
 * worker-applied flow also records an admin's own action against {@code assignedByAdminId} (e.g. an
 * admin approving a worker's own application), whereas a real column stays correct regardless of how
 * {@code assignedByAdminId} is used elsewhere. {@code VacancyApplicationService.directAssign} is the
 * first real writer, always stamping {@link #ADMIN_ASSIGNED}.</p>
 */
public enum ApplicationSource {
    WORKER_APPLIED,
    ADMIN_ASSIGNED
}
