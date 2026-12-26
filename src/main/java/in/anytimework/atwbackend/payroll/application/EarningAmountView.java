package in.anytimework.atwbackend.payroll.application;

import in.anytimework.atwbackend.payroll.credit.domain.EarningLineKind;
import in.anytimework.atwbackend.payroll.engine.PayDestination;
import in.anytimework.atwbackend.payroll.paystructure.domain.ComponentKind;
import in.anytimework.atwbackend.payroll.paystructure.domain.PaySection;
import io.swagger.v3.oas.annotations.media.Schema;

import java.math.BigDecimal;
import java.time.YearMonth;
import java.util.UUID;

/**
 * One month total on a report's earnings list (design §20.4): the pay slip groups a worker's earning lines, and the
 * salary sheet a company's, by (component, destination). The name and kind are the component's on the newest Pay
 * Structure version the month's credits used (a rename shows the new name). The amount is rounded up to the paisa
 * like every month total (spec §9.1).
 *
 * <p><b>Month-end adjustment rows</b> (step 2b, plan §18 AU). The Fixed-mode month-end adjustment's lines name no
 * component, so they are rows of their own, listed after the component rows. The pay slip has one per (work month,
 * destination), named after the month it adjusts (e.g. "Month-end adjustment (Jan 2027)") with that month in
 * {@code workMonth}: a difference posted after its month was released is paid in a later month, and the name says
 * which month it belongs to. The salary sheet has one per worker, "Month-end adjustment", adding up every adjustment
 * paid in the month, so it has no {@code workMonth}.</p>
 *
 * @param payComponentId the component; empty for a month-end adjustment row
 * @param name           on the pay slip: the payslip name (the name when blank); on the salary sheet: the component's
 *                       name. A month-end adjustment row: "Month-end adjustment (MMM yyyy)" on the pay slip,
 *                       "Month-end adjustment" on the salary sheet
 * @param kind           the component kind; for a Benefit paid into a fund it says which fund (e.g. Statutory Bonus,
 *                       EL); empty for a month-end adjustment row
 * @param goesTo         WALLET, or FUND for the part paid into the Benefit's fund
 * @param lineKind       {@link EarningLineKind#COMPONENT} for a component's row (a correction's change on the
 *                       component, an ARREARS line, is totalled into it) or
 *                       {@link EarningLineKind#MONTH_END_ADJUSTMENT} for a month-end adjustment row
 * @param workMonth      the month a pay slip's month-end adjustment row adjusts; empty for every other row, and on the
 *                       salary sheet
 */
public record EarningAmountView(
        @Schema(description = "The Pay Structure component; empty for a month-end adjustment row, which has no "
                + "component.", nullable = true)
        UUID payComponentId,
        @Schema(description = "Pay slip: the component's payslip name (its name when blank); salary sheet: the "
                + "component's name. A month-end adjustment row is named \"Month-end adjustment (MMM yyyy)\" on the "
                + "pay slip, after the month it adjusts, and \"Month-end adjustment\" on the salary sheet.",
                example = "Basic Salary")
        String name,
        @Schema(description = "The component kind; for a Benefit paid into a fund it says which fund (e.g. "
                + "STATUTORY_BONUS, EARNED_LEAVE). Empty for a month-end adjustment row.", nullable = true)
        ComponentKind kind,
        PaySection section,
        PayDestination goesTo,
        BigDecimal amount,
        @Schema(description = "What the row adds up: COMPONENT (a Pay Structure component's lines, a correction's "
                + "change on it included) or MONTH_END_ADJUSTMENT (the Fixed-mode month-end adjustment, step 2b: "
                + "either sign, no component, listed after the component rows).", example = "COMPONENT")
        EarningLineKind lineKind,
        @Schema(description = "Pay slip, month-end adjustment rows only: the month the row adjusts (yyyy-MM). A "
                + "difference posted after that month was released is paid in a later month, so it can be earlier "
                + "than the slip's month. Empty for every other row, and on the salary sheet (its one adjustment row "
                + "adds up every adjustment paid in the month).", nullable = true, example = "2027-01")
        YearMonth workMonth) {

    /** A component's row: {@link EarningLineKind#COMPONENT}, without a work month. */
    public EarningAmountView(UUID payComponentId, String name, ComponentKind kind, PaySection section,
                             PayDestination goesTo, BigDecimal amount) {
        this(payComponentId, name, kind, section, goesTo, amount, EarningLineKind.COMPONENT, null);
    }
}
