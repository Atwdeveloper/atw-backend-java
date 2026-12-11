package in.anytimework.atwbackend.payroll.application;

import java.math.BigDecimal;
import java.util.UUID;

/** Sec 9.4: "Salary sheet, register: per company, that company's days only." One row per worker, totaled across that worker's credits for ONE company+month. */
public record SalarySheetRowView(
        UUID workerId,
        String workerCode,
        String workerName,
        int creditDaysCount,
        BigDecimal totalGrossEarning,
        BigDecimal totalEmployeePf,
        BigDecimal totalEmployeeEsic,
        BigDecimal totalEmployerPf,
        BigDecimal totalEmployerEsic,
        BigDecimal totalGratuity,
        BigDecimal totalDeductions,
        BigDecimal totalNet
) {
}
