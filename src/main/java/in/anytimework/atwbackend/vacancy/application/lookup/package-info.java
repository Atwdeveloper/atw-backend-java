/**
 * Public, read-only API of the vacancy module (Spring Modulith named interface "api"): other modules
 * resolving a {@code vacancy_application_id} to the detail they need (its owning vacancy/worker/company,
 * pay-structure type, scheduled shift-end, whether the assignment is still active) go through {@link
 * in.anytimework.atwbackend.vacancy.application.lookup.VacancyApplicationLookupService} here, never the
 * full-CRUD {@code VacancyApplicationService}/{@code VacancyService} or anything in {@code vacancy.domain}
 * directly - mirrors every other module's identical {@code application.lookup} split (e.g. {@code
 * company.application.lookup}, {@code worker.application.lookup}).
 *
 * <p>This package's first real consumer is the {@code attendance} module: a manual attendance entry, a
 * forgotten-checkout approval, and EL-balance consumption all need to resolve plain facts about the
 * vacancy behind a {@code vacancy_application_id} (the scheduled shift-end time for the forgotten-checkout
 * "never move it later" ceiling; the vacancy's pay-structure type for the SALARY-only EL-eligibility rule;
 * the owning company for EL balance scoping) without ever reaching into {@code vacancy.domain}'s
 * repositories or entities directly.</p>
 */
@org.springframework.modulith.NamedInterface("api")
package in.anytimework.atwbackend.vacancy.application.lookup;
