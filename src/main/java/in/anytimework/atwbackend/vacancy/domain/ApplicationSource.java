package in.anytimework.atwbackend.vacancy.domain;

/**
 * How a {@link VacancyApplication} row came to exist: a worker applying themselves, versus an admin
 * directly assigning them to a published vacancy.
 *
 * <p><strong>Not wired to any column - flagged for developer decision.</strong> {@code V45__vacancy.sql}
 * (read first, as the authoritative schema for this phase) does not define a {@code source}/
 * {@code application_source} column on {@code vacancy_application} - the table only carries
 * {@code status} plus a nullable {@code assigned_by_admin_id}, from which a source could plausibly be
 * derived ({@code null} -&gt; worker-applied, non-null -&gt; admin-assigned) without a stored column at
 * all. This type is defined now, as asked, so the name exists for Phase 2 to adopt, but is
 * deliberately left unreferenced by {@link VacancyApplication} rather than inventing a migration
 * column the schema stage never created. Before Phase 2 relies on this: either (a) confirm deriving it
 * from {@code assignedByAdminId} is sufficient and wire a computed accessor, or (b) add a real
 * {@code application_source} column via a new migration if it needs to be independently queryable/
 * filterable - do not silently add either without that decision.</p>
 */
public enum ApplicationSource {
    WORKER_APPLIED,
    ADMIN_ASSIGNED
}
