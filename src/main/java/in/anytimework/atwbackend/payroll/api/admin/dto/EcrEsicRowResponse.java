package in.anytimework.atwbackend.payroll.api.admin.dto;

import in.anytimework.atwbackend.payroll.application.EcrEsicRowView;

import java.math.BigDecimal;
import java.util.UUID;

/**
 * Sec 9.4 ECR/ESIC file row - the correct DATA, not a literal upload-ready government-portal file (see
 * {@link EcrEsicRowView}'s own Javadoc). {@code uanNumber}/{@code esicNumber} null means missing (already
 * surfaced as a {@code PayrollAnomaly} by the credit engine itself).
 */
public record EcrEsicRowResponse(
        UUID workerId, String workerCode, String workerName, String uanNumber, String esicNumber,
        BigDecimal totalEmployeePf, BigDecimal totalEmployerPf, BigDecimal totalEmployeeEsic, BigDecimal totalEmployerEsic
) {
    public static EcrEsicRowResponse from(EcrEsicRowView v) {
        return new EcrEsicRowResponse(v.workerId(), v.workerCode(), v.workerName(), v.uanNumber(), v.esicNumber(),
                v.totalEmployeePf(), v.totalEmployerPf(), v.totalEmployeeEsic(), v.totalEmployerEsic());
    }
}
