/**
 * Public, read-only API of the payroll module (Spring Modulith named interface "api"): other modules
 * depend on {@link in.anytimework.atwbackend.payroll.application.lookup.PayrollRateLookupService}/
 * {@link in.anytimework.atwbackend.payroll.application.lookup.PayComponentLookupService} (legacy data, read-only
 * since payroll redesign step 1b) here, never on the full-CRUD {@code PayrollRateService}/
 * {@code PayrollSettingService} in the parent {@code application} package, which stay internal. Mirrors exactly why
 * {@code masterdata.application.lookup}/{@code company.application.lookup} are their own sub-package
 * rather than the whole {@code application} package being the named interface - those full-CRUD classes
 * must stay public (the admin controllers in a sibling package call them).
 */
@org.springframework.modulith.NamedInterface("api")
package in.anytimework.atwbackend.payroll.application.lookup;
