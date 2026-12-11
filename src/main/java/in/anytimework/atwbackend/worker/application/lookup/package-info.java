/**
 * Public, read-only API of the worker module (Spring Modulith named interface "api"): other modules
 * depend on {@link in.anytimework.atwbackend.worker.application.lookup.WorkerLookupService} here for a
 * worker's own identity/status, never on {@code WorkerService} or anything in {@code worker.domain}
 * directly - the narrow, purpose-built carve-out the parent {@code worker.application}'s own
 * {@code package-info.java} already recommended before any module needed one ("prefer carving out a
 * narrow, purpose-built sub-package for just that need, mirroring masterdata.application.lookup's
 * split from its own admin-CRUD services").
 *
 * <p>Unlike {@code company.application.lookup}/{@code masterdata.application.lookup} (whose parent
 * {@code application} package is deliberately left un-annotated, precisely so their broad admin-CRUD
 * services stay un-exposed to other modules), the parent {@code worker.application} is already its own
 * "api" named interface - {@code WorkerService} and the other services there are already
 * Modulith-visible to any module willing to depend on them (see that package's own Javadoc for why).
 * So this sub-package being a named interface too doesn't narrow Modulith-level visibility the way it
 * does for company/masterdata; {@code identity.application.lookup} is in the exact same position
 * relative to its own already-"api" parent {@code identity.application} - mirror that precedent, not
 * company's/masterdata's. What this package still buys, same as there: a single, focused, intentional
 * read contract ({@link in.anytimework.atwbackend.worker.application.lookup.WorkerSummary} -
 * id/workerCode/fullName/status only, none of the address/bank/KYC/designation/skill detail the rest of
 * this module carries) that a future consumer (attendance, payroll, ...) should prefer over this
 * module's much wider surface, as a matter of deliberate convention rather than a Modulith-enforced
 * one.</p>
 */
@org.springframework.modulith.NamedInterface("api")
package in.anytimework.atwbackend.worker.application.lookup;
