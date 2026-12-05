/**
 * Public, read-only API of the attendance module (Spring Modulith named interface "api"). The uniform
 * module's order-eligibility computation is the first cross-module CONSUMER this module has ever had -
 * every existing cross-module edge involving attendance runs the other way (e.g.
 * {@code attendance.application.PayrollCreditSweepService} calls INTO payroll, never the reverse), so
 * nothing in {@code attendance} was previously exposed to another module at all. This narrow lookup
 * sub-package is created fresh for that need, rather than widening the whole (much larger)
 * {@code attendance.application} package - same "narrow, purpose-built sub-package" convention
 * {@code worker.application.lookup}/{@code payroll.application.lookup} already establish for their own
 * modules.
 */
@org.springframework.modulith.NamedInterface("api")
package in.anytimework.atwbackend.attendance.application.lookup;
