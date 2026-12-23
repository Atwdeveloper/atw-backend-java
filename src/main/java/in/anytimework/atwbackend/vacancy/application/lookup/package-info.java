/**
 * Public API of the vacancy module (Spring Modulith named interface "api"): other modules
 * resolving a {@code vacancy_application_id} to the detail they need (its owning vacancy/worker/company,
 * pay-structure type, scheduled shift-end, whether the assignment is still active) go through {@link
 * in.anytimework.atwbackend.vacancy.application.lookup.VacancyAssignmentLookupService} here, never the
 * full-CRUD {@code VacancyApplicationService}/{@code VacancyService} or anything in {@code vacancy.domain}
 * directly - mirrors every other module's identical {@code application.lookup} split (e.g. {@code
 * company.application.lookup}, {@code worker.application.lookup}).
 *
 * <p>Besides those reads it holds: the few writes other modules may make
 * ({@link in.anytimework.atwbackend.vacancy.application.lookup.VacancyAssignmentEndingService}); the shift-calendar
 * rules the attendance and vacancy modules share
 * ({@link in.anytimework.atwbackend.vacancy.application.lookup.ShiftCalendar}, plan §18 AO-Q4); the fresh
 * "is this assignment still active?" read a check-in makes just before it saves ({@code isActive}); and
 * {@link in.anytimework.atwbackend.vacancy.application.lookup.VacancyAssignmentEndedEvent}, which every assignment
 * ending publishes and the attendance module listens for (plan §18 AO-Q3).</p>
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
