package in.anytimework.atwbackend.payroll.application;

import in.anytimework.atwbackend.payroll.engine.PayDestination;
import in.anytimework.atwbackend.payroll.paystructure.domain.ComponentKind;
import in.anytimework.atwbackend.payroll.paystructure.domain.PaySection;

import java.math.BigDecimal;
import java.util.UUID;

/**
 * One Pay Structure component's month total on a report (design §20.4): the pay slip groups a worker's earning lines,
 * and the salary sheet a company's, by (component, destination). The name and kind are the component's on the newest
 * Pay Structure version the month's credits used (a rename shows the new name). The amount is rounded up to the paisa
 * like every month total (spec §9.1).
 *
 * @param name   on the pay slip: the payslip name (the name when blank); on the salary sheet: the component's name.
 *               Empty only for a system line without a component (Phase 2)
 * @param kind   the component kind; for a Benefit paid into a fund it says which fund (e.g. Statutory Bonus, EL)
 * @param goesTo WALLET, or FUND for the part paid into the Benefit's fund
 */
public record EarningAmountView(UUID payComponentId, String name, ComponentKind kind, PaySection section,
                                PayDestination goesTo, BigDecimal amount) {
}
