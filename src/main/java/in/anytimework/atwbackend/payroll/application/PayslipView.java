package in.anytimework.atwbackend.payroll.application;

import java.math.BigDecimal;
import java.time.YearMonth;
import java.util.List;
import java.util.UUID;

/**
 * Sec 9.4: "Pay slip: one ATW slip per worker per month; bonus and EL shown as separate lines ('advance
 * bonus' where disbursed daily)." Aggregated across EVERY company/assignment this worker had a credit
 * under this month - "one ATW slip per worker", not per company, per the spec's own words.
 */
public record PayslipView(
        UUID workerId,
        String workerCode,
        String workerName,
        YearMonth yearMonth,
        BigDecimal totalGrossEarning,
        BigDecimal totalBasic,
        BigDecimal totalHra,
        BigDecimal totalConveyance,
        BigDecimal totalBonus,
        BigDecimal totalEl,
        BigDecimal totalEmployeePf,
        BigDecimal totalEmployeeEsic,
        BigDecimal totalEmployerPf,
        BigDecimal totalEmployerEsic,
        BigDecimal totalGratuity,
        BigDecimal totalDeductions,
        BigDecimal totalOvertimeGross,
        BigDecimal totalNet,
        List<PayrollCreditView> lineItems
) {
}
