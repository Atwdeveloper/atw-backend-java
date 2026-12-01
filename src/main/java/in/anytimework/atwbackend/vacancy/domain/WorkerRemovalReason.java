package in.anytimework.atwbackend.vacancy.domain;

/**
 * The short, fixed list of reasons a company/admin-initiated worker removal
 * ({@link AssignmentEndedReason#COMPANY_REMOVAL}) may cite - distinct from
 * {@code assignmentEndedReason}, which is the broader ending CATEGORY (see {@link VacancyApplication}'s
 * class Javadoc). The governing spec asks for "a reason (from a short fixed list you may define
 * sensibly)" without naming the list itself - this is that deliberately small, sensible default set;
 * {@link #OTHER} covers anything not worth a dedicated value. Required unless the removal is
 * {@code companyCaused} (the company itself suspended/ended, not the worker's fault - see
 * {@code VacancyApplicationService#removeWorker}'s own Javadoc for the exact rule).
 */
public enum WorkerRemovalReason {
    PERFORMANCE,
    MISCONDUCT,
    ROLE_ENDED,
    OTHER
}
