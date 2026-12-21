/**
 * Public, read-only API of the payroll module (Spring Modulith named interface "api"): other modules
 * depend on {@link in.anytimework.atwbackend.payroll.application.lookup.PayrollSettingLookup} (Payroll Settings,
 * step 1c), {@link in.anytimework.atwbackend.payroll.application.lookup.PayrollRateLookupService} (the old engine's
 * statutory percentages, read from the Statutory screen since step 1c) and
 * {@link in.anytimework.atwbackend.payroll.application.lookup.PayComponentLookupService} (legacy data, read-only
 * since step 1b) here, never on the services behind the admin screens (for example
 * {@code payroll.settings.application.PayrollSettingService}), which stay internal. Mirrors exactly why
 * {@code masterdata.application.lookup}/{@code company.application.lookup} are their own sub-package
 * rather than the whole {@code application} package being the named interface - those classes must stay public
 * (the admin controllers in a sibling package call them).
 *
 * <p>{@code payroll.settings.domain.PayrollSettingKey} is part of the same "api" interface (type-level
 * {@code @NamedInterface}), because callers name the setting they read.</p>
 */
@org.springframework.modulith.NamedInterface("api")
package in.anytimework.atwbackend.payroll.application.lookup;
