package in.anytimework.atwbackend.payroll.statutory.application;

import in.anytimework.atwbackend.payroll.statutory.domain.PaidBy;

import java.math.BigDecimal;
import java.util.List;
import java.util.UUID;

/**
 * The money part of the impact preview: every row worked out on one sample monthly base, before and after the
 * change (plan §4.2, e.g. "switching off Admin Charges saves the company ₹50 a month on a ₹10,000 base").
 *
 * @param workerDeductionBefore total of the WORKER rows (deducted from the worker's payout) before the change
 * @param companyCostBefore     total of the COMPANY rows (added to the company bill) before the change
 */
public record StatutorySampleView(
        BigDecimal monthlyBase,
        List<Row> rows,
        BigDecimal workerDeductionBefore,
        BigDecimal workerDeductionAfter,
        BigDecimal companyCostBefore,
        BigDecimal companyCostAfter,
        List<String> notes
) {

    /** One row; {@code paidByBefore} is {@code null} for a new row. */
    public record Row(UUID componentId, String name, PaidBy paidByBefore, PaidBy paidByAfter,
                      BigDecimal amountBefore, BigDecimal amountAfter) {
    }
}
