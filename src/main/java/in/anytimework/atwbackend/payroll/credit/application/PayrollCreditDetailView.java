package in.anytimework.atwbackend.payroll.credit.application;

import in.anytimework.atwbackend.payroll.application.lookup.DeductionAmount;
import in.anytimework.atwbackend.payroll.credit.domain.EarningLineKind;
import in.anytimework.atwbackend.payroll.engine.PayDestination;
import in.anytimework.atwbackend.payroll.paystructure.domain.ComponentKind;
import in.anytimework.atwbackend.payroll.paystructure.domain.PaySection;
import in.anytimework.atwbackend.payroll.statutory.domain.PaidBy;
import tools.jackson.databind.JsonNode;

import java.math.BigDecimal;
import java.util.List;
import java.util.UUID;

/**
 * One credit with everything that explains it (design §20.4, spec §0.2 "every amount can be explained later"): the
 * header ({@link PayrollCreditView}), the versions it used, its earning, statutory and deduction lines, and the
 * snapshot of the settings and facts the engine used. Only the single-credit detail builds this (one query per line
 * table); the list never does.
 *
 * @param credit     the header, exactly as the list shows it
 * @param versions   the rule versions the credit used
 * @param earnings   one line per Pay Structure component paid, in the version's screen order
 * @param statutory  one line per statutory row worked out (a ₹0 line is kept when its note explains it, e.g. capped)
 * @param deductions what each worker deduction actually took from this credit, with its reason (after the walls)
 * @param snapshot   the JSON saved with the credit ({@code payroll_credit.settings_snapshot}): settings, facts,
 *                   statutory versions and eligibility decisions
 */
public record PayrollCreditDetailView(PayrollCreditView credit, Versions versions, List<EarningLine> earnings,
                                      List<StatutoryLine> statutory, List<DeductionAmount> deductions,
                                      JsonNode snapshot) {

    /**
     * The versions a credit used (plan §18 AI-20).
     *
     * @param vacancyPayStructureId the vacancy's lock period (it leads to the company's values)
     * @param payStructureVersionId the Pay Structure version
     * @param payStructureVersionNo that version's number inside its Pay Structure
     * @param minimumWageRateId     the minimum wage rate in force
     */
    public record Versions(UUID vacancyPayStructureId, UUID payStructureVersionId, Integer payStructureVersionNo,
                           UUID minimumWageRateId) {
    }

    /**
     * One earning line. {@code name}, {@code payslipName} and {@code kind} are the component's on the credit's own Pay
     * Structure version (empty for a system line without a component, Phase 2).
     *
     * @param insidePayRate whether the component is inside the pay rate (a breakup part) or paid on top
     * @param extraPayPart  whether this is the Extra Pay part of a component (paid by an Extra Pay credit)
     * @param goesTo        WALLET, or FUND for a Benefit paid into its fund (which fund = the component kind)
     */
    public record EarningLine(UUID payComponentId, String name, String payslipName, ComponentKind kind,
                              PaySection section, EarningLineKind lineKind, boolean insidePayRate,
                              boolean extraPayPart, PayDestination goesTo, BigDecimal amount) {
    }

    /**
     * One statutory line. {@code categoryCode}, {@code name}, {@code reportField} and {@code ratePercent} come from the
     * rate row the credit used ({@code statutory_component_rate}), which never changes once in force.
     *
     * @param reportField where the amount goes in the ECR / ESIC file
     * @param baseAmount  the wages the rate was applied to
     * @param note        why the line is what it is (e.g. capped at the ceiling, moved at age 58); usually empty
     */
    public record StatutoryLine(UUID statutoryComponentId, UUID statutoryComponentRateId, String categoryCode,
                                String name, PaidBy paidBy, String reportField, BigDecimal ratePercent,
                                BigDecimal baseAmount, BigDecimal amount, String note) {
    }
}
