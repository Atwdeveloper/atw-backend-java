package in.anytimework.atwbackend.payroll.api.admin.dto;

import in.anytimework.atwbackend.payroll.application.SalarySheetRowView;

import java.math.BigDecimal;
import java.util.UUID;

/** Sec 9.4 salary sheet/register row - one per worker, that company's days only for the requested month. */
public record SalarySheetRowResponse(
        UUID workerId, String workerCode, String workerName, int creditDaysCount, BigDecimal totalGrossEarning,
        BigDecimal totalEmployeePf, BigDecimal totalEmployeeEsic, BigDecimal totalEmployerPf, BigDecimal totalEmployerEsic,
        BigDecimal totalGratuity, BigDecimal totalDeductions, BigDecimal totalNet
) {
    public static SalarySheetRowResponse from(SalarySheetRowView v) {
        return new SalarySheetRowResponse(v.workerId(), v.workerCode(), v.workerName(), v.creditDaysCount(),
                v.totalGrossEarning(), v.totalEmployeePf(), v.totalEmployeeEsic(), v.totalEmployerPf(),
                v.totalEmployerEsic(), v.totalGratuity(), v.totalDeductions(), v.totalNet());
    }
}
