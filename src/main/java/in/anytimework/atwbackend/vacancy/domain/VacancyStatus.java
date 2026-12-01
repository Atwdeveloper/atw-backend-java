package in.anytimework.atwbackend.vacancy.domain;

/**
 * Lifecycle state of a vacancy posting.
 *
 * <pre>
 * DRAFT -&gt; PUBLISHED -&gt; CANCELLED
 *                    -&gt; COMPLETED
 * </pre>
 *
 * No other transitions exist. A {@code DRAFT} vacancy is freely editable and, if abandoned, is
 * hard-deleted outright (nothing can reference it yet). Once {@code PUBLISHED}, a vacancy is NEVER
 * deleted - the only way out is {@code CANCELLED} (an admin-initiated stop, Phase 2) or
 * {@code COMPLETED} (ran its course, Phase 2). Both terminal values already exist here, and
 * {@link Vacancy}'s field-locking rules already assume {@code PUBLISHED} is not necessarily the final
 * state, even though Phase 1 never actually writes {@code CANCELLED}/{@code COMPLETED} - no
 * transition method into either exists yet; only {@link Vacancy#publish} (DRAFT -&gt; PUBLISHED) is
 * implemented this phase. See {@code vacancy_status_history} for the per-transition audit trail.
 */
public enum VacancyStatus {
    DRAFT,
    PUBLISHED,
    CANCELLED,
    COMPLETED
}
