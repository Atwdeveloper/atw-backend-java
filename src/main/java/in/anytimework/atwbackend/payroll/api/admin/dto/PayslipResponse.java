package in.anytimework.atwbackend.payroll.api.admin.dto;

import in.anytimework.atwbackend.payroll.application.PayslipView;

import java.math.BigDecimal;
import java.time.YearMonth;
import java.util.List;
import java.util.UUID;

/** Sec 9.4 pay slip - see {@link PayslipView}'s own Javadoc for why this is per worker, never per company. */
public record PayslipResponse(
        UUID workerId, String workerCode, String workerName, YearMonth yearMonth, BigDecimal totalGrossEarning,
        BigDecimal totalBasic, BigDecimal totalHra, BigDecimal totalConveyance, BigDecimal totalBonus, BigDecimal totalEl,
        BigDecimal totalEmployeePf, BigDecimal totalEmployeeEsic, BigDecimal totalEmployerPf, BigDecimal totalEmployerEsic,
        BigDecimal totalGratuity, BigDecimal totalDeductions, BigDecimal totalOvertimeGross, BigDecimal totalNet,
        List<PayrollCreditResponse> lineItems
) {
    public static PayslipResponse from(PayslipView v) {
        return new PayslipResponse(v.workerId(), v.workerCode(), v.workerName(), v.yearMonth(), v.totalGrossEarning(),
                v.totalBasic(), v.totalHra(), v.totalConveyance(), v.totalBonus(), v.totalEl(), v.totalEmployeePf(),
                v.totalEmployeeEsic(), v.totalEmployerPf(), v.totalEmployerEsic(), v.totalGratuity(), v.totalDeductions(),
                v.totalOvertimeGross(), v.totalNet(), v.lineItems().stream().map(PayrollCreditResponse::from).toList());
    }
}
